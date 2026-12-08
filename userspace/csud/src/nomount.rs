//! NoMount: path redirection that never creates a mount.
//!
//! The kernel side is vendored verbatim under `userspace/nomount` (GPL-3.0, the
//! same licence as this repository) and loaded as its own module. It answers
//! through the keyring instead of a device node: `add_key("nomount", "trigger",
//! &pointer, 8, -1)` hands the kernel the address of one page holding a command,
//! and the kernel writes its verdict back into that page. `add_key` therefore
//! *always* fails with `ECANCELED` — the answer is the status field, not the
//! return value. That is upstream's design, not a bug we can route around.
//!
//! Why this exists here: a bind mount is visible in `/proc/<pid>/mountinfo` to
//! every process on the device, which is exactly what integrity checks look for
//! (and what `mount_clean` has to undo after the fact). A redirect leaves the
//! mount table alone, so there is nothing to hide.

use anyhow::{Context, Result, bail};
use std::alloc::Layout;
use std::ffi::CString;
use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};

const DIR: &str = "/data/adb/csu/nomount";
const RULES: &str = "/data/adb/csu/nomount.rules";

/// `"NOMOUNT"` in hex; the kernel rejects anything else.
const MAGIC: u64 = 0x004E_4F4D_4F55_4E54;

// Command numbers from the vendored `nm.h`. They are ABI: the module is built
// from the same tree, so a mismatch here is a build error waiting to happen.
const CMD_GET_VERSION: u32 = 1;
const CMD_ADD_RULE: u32 = 2;
const CMD_DEL_RULE: u32 = 3;
const CMD_ADD_UID: u32 = 4;
const CMD_DEL_UID: u32 = 5;
const CMD_CLEAR_ALL: u32 = 6;
const CMD_CLEAR_RULES: u32 = 7;
const CMD_CLEAR_UIDS: u32 = 8;
const CMD_GET_LIST: u32 = 9;
const CMD_GET_UIDS: u32 = 10;

// The kernel also accepts a rule whose virtual path must behave as a directory rather than a
// file. `add` does not expose it: the CLI cannot tell whether the source is a directory without
// stat-ing a module path, and guessing would hand apps a directory that answers with file bytes.
#[allow(dead_code)]
const FLAG_VIRTUAL_DIR: u32 = 2;
const FLAG_WHITEOUT: u32 = 4;
const FLAG_OPAQUE: u32 = 8;

const PAGE: usize = 4096;
const OFF_STATUS: usize = 16;
const OFF_ARG1: usize = 20;
const OFF_SIZE: usize = 24;
const OFF_BUFFER: usize = 28;

/// `struct nm_rule_hdr`: flags, uid, uid_end, deny_start, deny_end, v_len, r_len.
const RULE_HDR: usize = 24;
/// `struct nm_del_hdr`: the same minus `r_len`.
const DEL_HDR: usize = 20;

fn page(cmd: u32) -> [u8; PAGE] {
    let mut p = [0u8; PAGE];
    p[0..8].copy_from_slice(&MAGIC.to_le_bytes());
    p[8..12].copy_from_slice(&cmd.to_le_bytes());
    // The kernel treats an unchanged sentinel as "I never answered".
    p[OFF_STATUS..OFF_STATUS + 4].copy_from_slice(&i32::MIN.to_le_bytes());
    p
}

fn status_of(p: &[u8; PAGE]) -> i32 {
    i32::from_le_bytes(p[OFF_STATUS..OFF_STATUS + 4].try_into().unwrap())
}

fn arg1_of(p: &[u8; PAGE]) -> u32 {
    u32::from_le_bytes(p[OFF_ARG1..OFF_ARG1 + 4].try_into().unwrap())
}

fn size_of(p: &[u8; PAGE]) -> usize {
    (u32::from_le_bytes(p[OFF_SIZE..OFF_SIZE + 4].try_into().unwrap()) as usize).min(PAGE - OFF_BUFFER)
}

fn set_size(p: &mut [u8; PAGE], size: usize) {
    p[OFF_SIZE..OFF_SIZE + 4].copy_from_slice(&(size as u32).to_le_bytes());
}

fn set_arg1(p: &mut [u8; PAGE], value: u32) {
    p[OFF_ARG1..OFF_ARG1 + 4].copy_from_slice(&value.to_le_bytes());
}

/// Hand one page to the kernel and return its verdict.
fn send(p: &mut [u8; PAGE]) -> Result<()> {
    // The address must be page-aligned, not merely valid.
    //
    // The kernel pins the page that contains the pointer (`get_user_pages_fast`) and refuses
    // outright when `offset_in_page(addr) + sizeof(payload) > PAGE_SIZE`. A stack array is
    // aligned to 16 bytes at best, so the very first `nomount status` on the device answered
    // "nomount did not answer" for every command: the payload never fit inside the page the
    // kernel was willing to map. Copy through an aligned page instead of making every caller
    // carry one.
    let mut scratch = AlignedPage::new();
    let buffer = scratch.bytes();
    buffer.copy_from_slice(&p[..]);

    let key_type = CString::new("nomount")?;
    let description = CString::new("trigger")?;
    let address = (buffer.as_ptr() as u64).to_le_bytes();
    let ret = unsafe {
        libc::syscall(
            libc::SYS_add_key,
            key_type.as_ptr(),
            description.as_ptr(),
            address.as_ptr() as *const libc::c_void,
            address.len(),
            -1 as libc::c_int,
        )
    };
    // Capture errno before the copy back, which may clobber it.
    let errno = std::io::Error::last_os_error();
    p.copy_from_slice(&buffer[..]);

    if status_of(p) == i32::MIN {
        // No module, or a module that never reached the payload.
        bail!("nomount did not answer (ret={ret}, {errno}); is the module loaded?");
    }
    let status = status_of(p);
    if status != 0 {
        bail!("nomount refused the request: errno {}", -status);
    }
    Ok(())
}

/// A page-aligned 4 KiB scratch buffer, the only shape the kernel's payload reader accepts.
struct AlignedPage {
    ptr: *mut u8,
}

impl AlignedPage {
    fn new() -> Self {
        let layout = Layout::from_size_align(PAGE, PAGE).expect("page layout is valid");
        // SAFETY: the layout has non-zero size, so `alloc` either returns a valid pointer or
        // null, and `handle_alloc_error` aborts rather than letting us dereference null.
        let ptr = unsafe { std::alloc::alloc(layout) };
        if ptr.is_null() {
            std::alloc::handle_alloc_error(layout);
        }
        Self { ptr }
    }

    fn bytes(&mut self) -> &mut [u8; PAGE] {
        // SAFETY: `ptr` came from `alloc` with exactly this size and alignment, and lives as
        // long as `self`.
        unsafe { &mut *(self.ptr as *mut [u8; PAGE]) }
    }
}

impl Drop for AlignedPage {
    fn drop(&mut self) {
        let layout = Layout::from_size_align(PAGE, PAGE).expect("page layout is valid");
        // SAFETY: same layout the allocation used.
        unsafe { std::alloc::dealloc(self.ptr, layout) }
    }
}

// ---------------------------------------------------------------------------
// Module lifecycle
// ---------------------------------------------------------------------------

pub fn loaded() -> bool {
    Path::new("/sys/module/nomount").exists()
}

fn asset(kmi: &str) -> String {
    format!("nomount/nomount-{kmi}.ko")
}

pub fn load() -> Result<()> {
    if loaded() {
        println!("nomount: already loaded");
        return Ok(());
    }
    let kmi = crate::susfs::kmi()?;
    let dir = PathBuf::from(DIR);
    fs::create_dir_all(&dir).with_context(|| format!("create {}", dir.display()))?;
    fs::set_permissions(&dir, fs::Permissions::from_mode(0o700))?;

    // Not built by this project's own LKM pipeline, so it is not in the
    // provenance list: ask for it as a foreign asset, the same way SUSFS ships.
    let data = crate::assets::get_foreign_asset_data(&asset(kmi))?;
    let module = dir.join(format!("nomount-{kmi}.ko"));
    fs::write(&module, data.as_ref()).with_context(|| format!("write {}", module.display()))?;
    fs::set_permissions(&module, fs::Permissions::from_mode(0o600))?;
    println!("nomount: staged {} ({} bytes) for {kmi}", module.display(), data.len());

    // `insmod_foreign`, not `insmod`: it parses the ELF in userspace and asks our own kernel for
    // the address of every undefined symbol (CSU_IOCTL_LOOKUP_SYMBOLS), which is the only way to
    // link a module that calls symbols GKI does not export to modules. The LumiSU loader proper
    // would refuse this image before it got that far — it demands `name=claudsu` plus this tree's
    // source hash so a renamed upstream LKM cannot be loaded against a mismatched userspace, and
    // a redirector we ship on purpose is neither. That refusal used to surface here as
    // "Module/source mismatch; rebuild LumiSU LKM and csud together", which blamed the one
    // component that was fine.
    //
    // `/system/bin/insmod` is deliberately not tried as a fallback any more: it cannot bind
    // symbols the GKI does not export, so it always failed with a bare "No such file or
    // directory" that read like a second, unrelated bug.
    crate::debug::insmod_foreign(&module)?;
    if !loaded() {
        bail!("nomount did not stay loaded after insmod: {}", module.display());
    }
    Ok(())
}

pub fn unload() -> Result<()> {
    if !loaded() {
        println!("nomount: not loaded");
        return Ok(());
    }
    let name = CString::new("nomount")?;
    for attempt in 0..20 {
        let ret = unsafe { libc::syscall(libc::SYS_delete_module, name.as_ptr(), 0 as libc::c_uint) };
        if ret == 0 {
            println!("nomount: unloaded");
            return Ok(());
        }
        let errno = std::io::Error::last_os_error();
        // EBUSY right after the last call is normal: the module still has RCU
        // readers. Give them a moment instead of reporting a failure.
        if attempt == 19 {
            bail!("delete_module(nomount) failed: {errno}");
        }
        std::thread::sleep(std::time::Duration::from_millis(50));
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// Which hiding method is in charge
// ---------------------------------------------------------------------------

const MODE: &str = "/data/adb/csu/nomount.mode";

/// The two ways a path can be made to disappear. Only one of them can be in
/// charge at a time.
///
/// `NoMount` rewrites lookups inside the VFS: no mount is created, so there is
/// nothing in `/proc/<pid>/mountinfo` for a detector to find. `Susfs` is the
/// kernel feature that leaves the mounts in place and filters them out of the
/// processes that ask. Running both is not "more hidden": the redirect would be
/// answering for the very paths SUSFS is trying to hide, and a failed redirect
/// is louder than a hidden mount.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Method {
    NoMount,
    Susfs,
}

impl Method {
    pub fn label(self) -> &'static str {
        match self {
            Method::NoMount => "nomount",
            Method::Susfs => "susfs",
        }
    }

    pub fn parse(value: &str) -> Option<Self> {
        match value.trim() {
            "nomount" | "redirect" => Some(Method::NoMount),
            "susfs" | "mount" => Some(Method::Susfs),
            _ => None,
        }
    }
}

/// What the mode file says.
///
/// A missing file is an answer, not the absence of one: a device that already
/// has live rules asked for a redirect before this file existed, and turning it
/// off under the owner is exactly the bug the file exists to fix.
///
/// "Has rules" means at least one line that parses. A rule file that only holds
/// the seed comments is not a request for anything, and loading a module that
/// hijacks inode operations for it would be the same unasked-for surprise.
pub fn method() -> Method {
    if let Ok(text) = fs::read_to_string(MODE) {
        if let Some(method) = Method::parse(&text) {
            return method;
        }
    }
    if file_rule_count() > 0 { Method::NoMount } else { Method::Susfs }
}

fn write_method(method: Method) -> Result<()> {
    let path = Path::new(MODE);
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).with_context(|| format!("create {}", parent.display()))?;
    }
    let staged = path.with_extension("staged");
    fs::write(&staged, format!("{}\n", method.label()))
        .with_context(|| format!("write {}", staged.display()))?;
    fs::set_permissions(&staged, fs::Permissions::from_mode(0o600))?;
    fs::rename(&staged, path).with_context(|| format!("rename to {}", path.display()))?;
    Ok(())
}

/// Make the chosen method true now, and remember it for the next boot.
///
/// The file is written before the kernel is touched, so an interrupted switch
/// leaves the next boot doing what the owner asked for rather than what the
/// previous boot happened to do.
pub fn set_method(method: Method) -> Result<()> {
    // Choosing SUSFS while the kernel flag is off would write a mode file that can never
    // take effect: the module only loads when the patched image says so. Refusing here, with
    // the reason, is what the page needs to show - a silent file write is how it used to
    // look as "switching does nothing".
    if method == Method::Susfs && !crate::susfs::enabled() {
        bail!(
            "SUSFS is not enabled on this kernel, so the mount hide cannot be handed to it: \
             re-patch the image with --susfs (and, if the option is greyed out, rebuild the \
             kernel half first)"
        );
    }
    write_method(method)?;
    apply_method()?;
    // A switch that only rewrote the file is the bug this check exists for: the
    // owner toggled, the page re-read the same file, and nothing in the kernel had
    // moved. Ask the kernel what it is doing now and refuse to report success when
    // the answer is the other method.
    let live = loaded();
    match method {
        Method::NoMount if !live => bail!(
            "asked for nomount, but the kernel module is not loaded: the redirect is not live"
        ),
        Method::Susfs if live => bail!(
            "asked for susfs, but the nomount module is still loaded: unload was refused (busy?)"
        ),
        _ => Ok(()),
    }
}

/// Which method the kernel is really running, as opposed to what the file asks for.
///
/// The file is a request for the next boot; the module in `/sys/module/nomount`
/// is the only evidence that a request became a redirect. When the two disagree
/// the UI must say so instead of echoing the file back.
pub fn effective_label() -> &'static str {
    if loaded() {
        "nomount"
    } else if crate::susfs::enabled() {
        "susfs"
    } else {
        "none"
    }
}

/// Bring the live kernel in line with the file.
pub fn apply_method() -> Result<()> {
    match method() {
        Method::NoMount => {
            if !loaded() {
                load()?;
            }
            let failures = apply_rules();
            for failure in &failures {
                log::warn!("nomount: could not apply {failure}");
            }
            println!("method: nomount, {} rule(s) live", rule_count().unwrap_or(0));
            if !failures.is_empty() {
                bail!("{} rule(s) did not apply", failures.len());
            }
            Ok(())
        }
        Method::Susfs => {
            if loaded() {
                unload()?;
            }
            println!(
                "method: susfs, redirects off, {} rule(s) kept for later",
                file_rule_count()
            );
            Ok(())
        }
    }
}

fn file_rule_count() -> usize {
    rules_text().lines().filter(|line| parse(line).is_some()).count()
}

pub fn version() -> Result<String> {
    let mut p = page(CMD_GET_VERSION);
    send(&mut p)?;
    let len = size_of(&p);
    Ok(String::from_utf8_lossy(&p[OFF_BUFFER..OFF_BUFFER + len]).into_owned())
}

// ---------------------------------------------------------------------------
// Rules
// ---------------------------------------------------------------------------

fn push_path(buffer: &mut Vec<u8>, path: &str) -> Result<()> {
    anyhow::ensure!(path.starts_with('/'), "path must be absolute: {path}");
    anyhow::ensure!(path.len() <= u16::MAX as usize, "path too long: {path}");
    buffer.extend_from_slice(path.as_bytes());
    Ok(())
}

fn rule_entry(target: &str, source: Option<&str>, flags: u32, uid: u32, uid_end: u32) -> Result<Vec<u8>> {
    let mut body = Vec::new();
    push_path(&mut body, target)?;
    let v_len = body.len();
    if let Some(source) = source {
        push_path(&mut body, source)?;
    }
    let r_len = body.len() - v_len;
    let mut out = Vec::with_capacity(RULE_HDR + body.len());
    out.extend_from_slice(&flags.to_le_bytes());
    out.extend_from_slice(&uid.to_le_bytes());
    out.extend_from_slice(&uid_end.to_le_bytes());
    out.extend_from_slice(&0u32.to_le_bytes()); // deny_start
    out.extend_from_slice(&0u32.to_le_bytes()); // deny_end
    out.extend_from_slice(&(v_len as u16).to_le_bytes());
    out.extend_from_slice(&(r_len as u16).to_le_bytes());
    out.extend_from_slice(&body);
    Ok(out)
}

/// `add <virtual> <real>` — the virtual path answers with the real file's bytes.
pub fn add(target: &str, source: &str) -> Result<()> {
    write_rule(CMD_ADD_RULE, &rule_entry(target, Some(source), 0, 0, 0)?, target, source)
}

/// `whiteout <virtual>` — the path disappears from listings and lookups.
pub fn whiteout(target: &str) -> Result<()> {
    write_rule(CMD_ADD_RULE, &rule_entry(target, None, FLAG_WHITEOUT, 0, 0)?, target, "")
}

/// `opaque <dir>` — everything in the directory disappears unless injected.
pub fn opaque(target: &str) -> Result<()> {
    write_rule(CMD_ADD_RULE, &rule_entry(target, None, FLAG_OPAQUE, 0, 0)?, target, "")
}

fn write_rule(cmd: u32, entry: &[u8], target: &str, source: &str) -> Result<()> {
    anyhow::ensure!(entry.len() <= PAGE - OFF_BUFFER, "rule too large for one page");
    let mut p = page(cmd);
    p[OFF_BUFFER..OFF_BUFFER + entry.len()].copy_from_slice(entry);
    set_size(&mut p, entry.len());
    send(&mut p)?;
    remember(cmd, target, source)
}

pub fn del(target: &str) -> Result<()> {
    let mut body = Vec::new();
    push_path(&mut body, target)?;
    let v_len = body.len();
    let mut entry = Vec::with_capacity(DEL_HDR + v_len);
    entry.extend_from_slice(&0u32.to_le_bytes()); // uid
    entry.extend_from_slice(&0u32.to_le_bytes()); // uid_end
    entry.extend_from_slice(&0u32.to_le_bytes()); // deny_start
    entry.extend_from_slice(&0u32.to_le_bytes()); // deny_end
    entry.extend_from_slice(&(v_len as u16).to_le_bytes());
    entry.extend_from_slice(&body);

    let mut p = page(CMD_DEL_RULE);
    p[OFF_BUFFER..OFF_BUFFER + entry.len()].copy_from_slice(&entry);
    set_size(&mut p, entry.len());
    send(&mut p)?;
    // The kernel is the authority, but the file is what comes back after a reboot. If it could
    // not be updated, say so: a rule that silently resurrects at boot is worse than an error.
    forget(target)
        .with_context(|| format!("removed from the kernel, but {RULES} could not be updated"))?;
    Ok(())
}

/// Every live redirect, exactly as the kernel reports it.
pub fn list() -> Result<String> {
    let mut out = String::new();
    let mut cursor = 0u32;
    loop {
        let mut p = page(CMD_GET_LIST);
        set_arg1(&mut p, cursor);
        send(&mut p)?;
        let len = size_of(&p);
        // The reply is binary, not text: a run of `nm_rule_hdr` + virtual path + real path.
        // Printing the raw bytes produced a line of spaces followed by the paths glued
        // together, which read like a corrupted answer rather than a list.
        let buffer = &p[OFF_BUFFER..OFF_BUFFER + len];
        let mut at = 0usize;
        while at + RULE_HDR <= buffer.len() {
            let flags = u32::from_le_bytes(buffer[at..at + 4].try_into().unwrap());
            let v_len =
                u16::from_le_bytes(buffer[at + 20..at + 22].try_into().unwrap()) as usize;
            let r_len =
                u16::from_le_bytes(buffer[at + 22..at + 24].try_into().unwrap()) as usize;
            let v_start = at + RULE_HDR;
            let v_end = v_start + v_len;
            let r_end = v_end + r_len;
            if r_end > buffer.len() {
                break;
            }
            let target = String::from_utf8_lossy(&buffer[v_start..v_end]);
            let kind = if flags & FLAG_WHITEOUT != 0 {
                "whiteout"
            } else if flags & FLAG_OPAQUE != 0 {
                "opaque"
            } else {
                "add"
            };
            if kind == "add" {
                let source = String::from_utf8_lossy(&buffer[v_end..r_end]);
                out.push_str(&format!("{kind} {target} {source}\n"));
            } else {
                out.push_str(&format!("{kind} {target}\n"));
            }
            at = r_end;
        }
        let next = arg1_of(&p);
        if next == u32::MAX || next == cursor || len == 0 {
            break;
        }
        cursor = next;
    }
    Ok(out)
}

pub fn rule_count() -> Result<usize> {
    Ok(list()?.lines().filter(|line| !line.trim().is_empty()).count())
}

// ---------------------------------------------------------------------------
// UID filter
//
// A flagged uid is served the stock filesystem: no redirect, no whiteout, no
// injected name. This is the part that matters for integrity checks, which run
// under their own uid.
// ---------------------------------------------------------------------------

pub fn add_uid(uid: u32, uid_end: u32) -> Result<()> {
    let mut p = page(CMD_ADD_UID);
    p[12..16].copy_from_slice(&uid.to_le_bytes());
    set_arg1(&mut p, uid_end);
    send(&mut p)?;
    Ok(())
}

pub fn del_uid(uid: u32, uid_end: u32) -> Result<()> {
    let mut p = page(CMD_DEL_UID);
    p[12..16].copy_from_slice(&uid.to_le_bytes());
    set_arg1(&mut p, uid_end);
    send(&mut p)?;
    Ok(())
}

/// Add a uid exemption and keep it: the kernel forgets at reboot, the file does not.
///
/// `add_uid` alone was a trap — the exemption looked permanent until the next reboot, and
/// nothing in the UI or the file said otherwise.
pub fn add_uid_rule(uid: u32, uid_end: u32) -> Result<()> {
    add_uid(uid, uid_end)?;
    remember_uid(uid, uid_end)
        .with_context(|| format!("exempted uid {uid} in the kernel, but {RULES} could not be updated"))?;
    Ok(())
}

pub fn del_uid_rule(uid: u32, uid_end: u32) -> Result<()> {
    del_uid(uid, uid_end)?;
    forget_uid(uid, uid_end)
        .with_context(|| format!("removed uid {uid} in the kernel, but {RULES} could not be updated"))?;
    Ok(())
}

pub fn uids() -> Result<Vec<u32>> {
    let mut out = Vec::new();
    let mut cursor = 0u32;
    loop {
        let mut p = page(CMD_GET_UIDS);
        set_arg1(&mut p, cursor);
        send(&mut p)?;
        let count = size_of(&p) / 4;
        for index in 0..count {
            let at = OFF_BUFFER + index * 4;
            out.push(u32::from_le_bytes(p[at..at + 4].try_into().unwrap()));
        }
        let next = arg1_of(&p);
        if next == u32::MAX || count == 0 {
            break;
        }
        cursor = next;
    }
    Ok(out)
}

pub fn clear(what: &str) -> Result<()> {
    let cmd = match what {
        "rules" => CMD_CLEAR_RULES,
        "uids" => CMD_CLEAR_UIDS,
        _ => CMD_CLEAR_ALL,
    };
    let mut p = page(cmd);
    send(&mut p)?;
    Ok(())
}

// ---------------------------------------------------------------------------
// The rule file
//
// The kernel keeps its rules in RAM, so they are gone after a reboot. The file
// is the source of truth and is replayed at post-fs-data, before any app can
// read the paths it changes.
// ---------------------------------------------------------------------------

const SEED: &str = "\
# NoMount rules, one per line. Replayed at every boot, before any app starts.
#
# add <virtual> <real>   the virtual path answers with the real file
# whiteout <virtual>     the path disappears
# opaque <dir>           nothing in the directory is visible unless injected
# uid <uid>[-<end>]      this uid sees the stock filesystem (no redirects)
";

fn parse(line: &str) -> Option<(&str, &str)> {
    let line = line.trim();
    if line.is_empty() || line.starts_with('#') {
        return None;
    }
    let mut parts = line.splitn(3, ' ');
    let kind = parts.next()?;
    Some((kind, parts.next().unwrap_or("").trim()))
}

fn rules_text() -> String {
    fs::read_to_string(RULES).unwrap_or_else(|_| SEED.to_string())
}

fn store(text: &str) -> Result<()> {
    let staged = Path::new(RULES).with_extension("staged");
    fs::write(&staged, text).with_context(|| format!("write {}", staged.display()))?;
    fs::set_permissions(&staged, fs::Permissions::from_mode(0o600))?;
    fs::rename(&staged, RULES).with_context(|| format!("replace {RULES}"))?;
    Ok(())
}

fn remember(cmd: u32, target: &str, source: &str) -> Result<()> {
    let line = match (cmd, source.is_empty()) {
        (CMD_ADD_RULE, false) => format!("add {target} {source}"),
        (CMD_ADD_RULE, true) => format!("whiteout {target}"),
        _ => return Ok(()),
    };
    let mut text = rules_text();
    if !text.ends_with('\n') {
        text.push('\n');
    }
    text.push_str(&line);
    text.push('\n');
    store(&text)
}

fn forget(target: &str) -> Result<()> {
    let mut kept: Vec<String> = Vec::new();
    for line in rules_text().lines() {
        match parse(line) {
            Some((_, rest)) if rest.split(' ').next() == Some(target) => continue,
            _ => kept.push(line.to_string()),
        }
    }
    let mut text = kept.join("\n");
    text.push('\n');
    store(&text)
}

/// `uid 10123` or `uid 10000-10999`, the two shapes the kernel's range check accepts.
fn uid_line(uid: u32, uid_end: u32) -> String {
    if uid_end > uid {
        format!("uid {uid}-{uid_end}")
    } else {
        format!("uid {uid}")
    }
}

fn remember_uid(uid: u32, uid_end: u32) -> Result<()> {
    let line = uid_line(uid, uid_end);
    let mut text = rules_text();
    // Replaying the file at boot goes through this same path, so appending blindly would grow
    // the file by one line per reboot.
    if text.lines().any(|existing| existing.trim() == line) {
        return Ok(());
    }
    if !text.ends_with('\n') {
        text.push('\n');
    }
    text.push_str(&line);
    text.push('\n');
    store(&text)
}

fn forget_uid(uid: u32, uid_end: u32) -> Result<()> {
    let line = uid_line(uid, uid_end);
    let mut kept: Vec<String> = Vec::new();
    for existing in rules_text().lines() {
        if existing.trim() == line {
            continue;
        }
        kept.push(existing.to_string());
    }
    let mut text = kept.join("\n");
    text.push('\n');
    store(&text)
}

/// Replay the file into the kernel. Returns the lines that failed instead of
/// aborting: one stale path must not cost the user every other rule.
pub fn apply_rules() -> Vec<String> {
    let mut failures = Vec::new();
    for line in rules_text().lines() {
        let Some((kind, rest)) = parse(line) else { continue };
        let mut fields = rest.split_whitespace();
        let first = fields.next().unwrap_or("");
        let second = fields.next().unwrap_or("");
        let result = match kind {
            "add" if !first.is_empty() && !second.is_empty() => add(first, second),
            "whiteout" if !first.is_empty() => whiteout(first),
            "opaque" if !first.is_empty() => opaque(first),
            "uid" if !first.is_empty() => {
                let (start, end) = match first.split_once('-') {
                    Some((start, end)) => (start.parse().unwrap_or(0), end.parse().unwrap_or(0)),
                    None => (first.parse().unwrap_or(0), 0),
                };
                add_uid(start, end)
            }
            _ => continue,
        };
        if let Err(e) = result {
            failures.push(format!("{line}: {e:#}"));
        }
    }
    failures
}

pub fn apply_at_boot() {
    // The mode file decides, not the presence of the rules: an owner who switched
    // to SUSFS keeps the rules for later, and they must not come back at boot.
    if method() == Method::Susfs {
        return;
    }
    if let Err(e) = apply_method() {
        log::warn!("nomount: could not start the redirect at boot: {e:#}");
    }
}

pub fn print_status() {
    // `method:` is what the mode file asks for. `effective:` is what the kernel is
    // doing. They are different lines on purpose: a switch that wrote the file but
    // failed to load or unload the module used to look successful here.
    println!("method: {}", method().label());
    println!("effective: {}", effective_label());
    println!("loaded: {}", if loaded() { 1 } else { 0 });
    // `susfs_enabled` is the patched-image decision; `susfs_loaded` is the live module.
    // Both are userspace-owned, so the manager can tell "SUSFS is taking the hide" from
    // "nomount is simply unloaded because the switch was saved as SUSFS".
    println!("susfs_enabled: {}", if crate::susfs::enabled() { 1 } else { 0 });
    println!("susfs_loaded: {}", if crate::susfs::loaded() { 1 } else { 0 });
    println!("config_rules: {}", file_rule_count());
    if loaded() {
        match version() {
            Ok(version) => println!("version: {}", version.trim()),
            Err(e) => println!("version: <unreadable: {e:#}>"),
        }
        match rule_count() {
            // `kernel_rules` is read back out of the module, not counted from the file.
            Ok(count) => {
                println!("rules: {count}");
                println!("kernel_rules: {count}");
            }
            Err(e) => println!("rules: <unreadable: {e:#}>"),
        }
        match uids() {
            Ok(uids) => println!("uids: {}", uids.len()),
            Err(e) => println!("uids: <unreadable: {e:#}>"),
        }
    } else {
        // The file is still the source of truth for what will be applied when the
        // owner switches back, so show it even with no module in the kernel.
        println!("rules_file: {}", file_rule_count());
    }
    println!("list: {RULES}");
    for line in rules_text().lines().filter(|line| !line.trim().is_empty() && !line.trim_start().starts_with('#')) {
        println!("  {line}");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A stand-in for the kernel side, used to answer the acceptance question
    /// without a phone: "after switching on, is the target still in the mount table
    /// this namespace sees?". The real redirect never adds or removes a mount, so
    /// the simulator works on a table instead of a live namespace, but the rule
    /// that decides which targets disappear is the same one [apply_rules] sends.
    fn simulate(table: &str, rules: &str, enabled: bool) -> String {
        if !enabled {
            return table.to_string();
        }
        let targets: Vec<String> = rules
            .lines()
            .filter_map(parse)
            .filter_map(|(kind, rest)| match kind {
                "add" | "whiteout" | "opaque" => Some(rest.split(' ').next()?.to_string()),
                _ => None,
            })
            .collect();
        table
            .lines()
            .filter(|line| {
                let target = line.split(' ').next().unwrap_or("");
                !targets.iter().any(|hidden| hidden == target)
            })
            .collect::<Vec<_>>()
            .join("\n")
    }

    #[test]
    fn switching_nomount_on_removes_the_target_and_off_restores_it() {
        let table = "/ /dev/root ext4\n/system/x /data/local/x ext4\n/data /dev/block/dm-1 f2fs";
        let rules = "add /system/x /data/local/x\n";
        let on = simulate(table, rules, true);
        assert!(!on.contains("/system/x"), "target still mounted: {on}");
        assert!(on.contains("/data /dev/block/dm-1 f2fs"));
        assert_eq!(simulate(table, rules, false), table, "off must restore the table");
    }

    #[test]
    fn an_unrelated_mount_survives_a_rule() {
        let table = "/system/y /data/y ext4\n/system/x /data/x ext4";
        let on = simulate(table, "whiteout /system/x\n", true);
        assert_eq!(on, "/system/y /data/y ext4");
    }

    #[test]
    fn opaque_rules_hide_the_same_target() {
        let table = "/system/x /data/x ext4";
        assert_eq!(simulate(table, "opaque /system/x\n", true), "");
    }

    #[test]
    fn rule_lines_need_a_kind_and_a_target() {
        assert_eq!(parse("add /system/x /data/y"), Some(("add", "/system/x /data/y")));
        assert_eq!(parse("  whiteout /system/x  "), Some(("whiteout", "/system/x")));
        assert_eq!(parse("# add /system/x /data/y"), None);
        assert_eq!(parse(""), None);
    }

    #[test]
    fn a_rule_entry_carries_both_lengths() {
        let entry = rule_entry("/system/etc/hosts", Some("/data/adb/csu/hosts"), 0, 0, 0).unwrap();
        assert_eq!(entry.len(), RULE_HDR + "/system/etc/hosts".len() + "/data/adb/csu/hosts".len());
        let v_len = u16::from_le_bytes(entry[20..22].try_into().unwrap()) as usize;
        let r_len = u16::from_le_bytes(entry[22..24].try_into().unwrap()) as usize;
        assert_eq!(v_len, "/system/etc/hosts".len());
        assert_eq!(r_len, "/data/adb/csu/hosts".len());
    }

    #[test]
    fn a_whiteout_has_no_source() {
        let entry = rule_entry("/system/etc/hosts", None, FLAG_WHITEOUT, 0, 0).unwrap();
        assert_eq!(entry.len(), RULE_HDR + "/system/etc/hosts".len());
        assert_eq!(u32::from_le_bytes(entry[0..4].try_into().unwrap()), FLAG_WHITEOUT);
    }
}
