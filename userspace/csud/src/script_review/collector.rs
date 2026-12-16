//! Read bounded regular files through a pinned namespace root. No shell or network.
use super::analysis::{self, SnapshotReader};
use super::model::{Invocation, Report, Source, SourceIdentity};
use std::collections::BTreeMap;
use std::fs::{File, Metadata, OpenOptions};
use std::io::Read;
#[cfg(unix)]
use std::os::{
    fd::{AsRawFd, FromRawFd},
    unix::{
        ffi::OsStrExt,
        fs::{MetadataExt, OpenOptionsExt},
    },
};
use std::path::{Component, Path, PathBuf};
pub const MAX_FILES: usize = 32;
pub const MAX_TOTAL_BYTES: usize = 256 * 1024;
pub const MAX_FILE_BYTES: usize = 64 * 1024;
fn forbidden(path: &Path) -> bool {
    ["/dev", "/proc", "/sys"]
        .iter()
        .any(|p| path.starts_with(p))
}
#[cfg(unix)]
fn identity(meta: &Metadata) -> SourceIdentity {
    SourceIdentity {
        dev: meta.dev(),
        ino: meta.ino(),
        size: meta.size(),
        mtime_sec: meta.mtime(),
        mtime_nsec: meta.mtime_nsec(),
        ctime_sec: meta.ctime(),
        ctime_nsec: meta.ctime_nsec(),
    }
}
#[cfg(unix)]
fn open_child(parent: &File, name: &std::ffi::OsStr, directory: bool) -> Result<File, String> {
    let name =
        std::ffi::CString::new(name.as_bytes()).map_err(|_| "rejected: NUL path component")?;
    let flags = libc::O_RDONLY
        | libc::O_NOFOLLOW
        | libc::O_NONBLOCK
        | libc::O_CLOEXEC
        | if directory { libc::O_DIRECTORY } else { 0 };
    // The descriptor is created here and transferred exactly once to File.
    let fd = unsafe { libc::openat(parent.as_raw_fd(), name.as_ptr(), flags) };
    if fd < 0 {
        return Err(format!(
            "unavailable: namespace source open: {}",
            std::io::Error::last_os_error()
        ));
    }
    Ok(unsafe { File::from_raw_fd(fd) })
}
#[cfg(unix)]
fn open_rooted_file(root: &File, path: &Path) -> Result<File, String> {
    #[cfg(any(target_os = "linux", target_os = "android"))]
    {
        #[repr(C)]
        struct OpenHow {
            flags: u64,
            mode: u64,
            resolve: u64,
        }
        let name = std::ffi::CString::new(path.as_os_str().as_bytes())
            .map_err(|_| "rejected: NUL source path")?;
        let how = OpenHow {
            flags: (libc::O_RDONLY | libc::O_NONBLOCK | libc::O_CLOEXEC) as u64,
            mode: 0,
            resolve: 0x10 | 0x02,
        };
        // RESOLVE_IN_ROOT anchors absolute symlinks; NO_MAGICLINKS rejects proc-fd traversal.
        let fd = unsafe {
            libc::syscall(
                libc::SYS_openat2,
                root.as_raw_fd(),
                name.as_ptr(),
                &raw const how,
                std::mem::size_of::<OpenHow>(),
            )
        };
        if fd >= 0 {
            return Ok(unsafe { File::from_raw_fd(fd as i32) });
        }
        let error = std::io::Error::last_os_error();
        if !matches!(
            error.raw_os_error(),
            Some(libc::ENOSYS | libc::EINVAL | libc::E2BIG)
        ) {
            return Err(format!("unavailable: rooted source open: {error}"));
        }
    }
    // Older kernels fall back conservatively: ordinary paths work, symlinks are unknown.
    let mut parent = root.try_clone().map_err(|e| e.to_string())?;
    let mut components = Vec::new();
    for c in path.components() {
        match c {
            Component::RootDir => {}
            Component::Normal(name) => components.push(name),
            _ => return Err("rejected: non-normal source path".into()),
        }
    }
    let (name, parents) = components
        .split_last()
        .ok_or("rejected: source path is root")?;
    for component in parents {
        parent = open_child(&parent, component, true)?;
    }
    open_child(&parent, name, false)
}
#[cfg(unix)]
fn reject_virtual_source(file: &File) -> Result<(), String> {
    #[cfg(any(target_os = "linux", target_os = "android"))]
    {
        // Inspect filesystem metadata before reading; never read pseudo-file contents.
        let mut stat: libc::statfs = unsafe { std::mem::zeroed() };
        if unsafe { libc::fstatfs(file.as_raw_fd(), &raw mut stat) } != 0 {
            return Err("unavailable: source filesystem metadata".into());
        }
        if matches!(
            stat.f_type as u64,
            0x9fa0 | 0x6265_6572 | 0x6462_6720 | 0x7363_6673 | 0x7472_6163 | 0x1cd1
        ) {
            return Err("rejected: pseudo-filesystem source".into());
        }
    }
    Ok(())
}

fn read_snapshot(root: &Path, path: &Path) -> Result<(Vec<u8>, SourceIdentity), String> {
    if !path.is_absolute() || forbidden(path) {
        return Err("rejected: non-absolute or special filesystem source".into());
    }
    #[cfg(not(unix))]
    {
        let _ = root;
        return Err("rejected: stable namespace snapshots require Unix".into());
    }
    #[cfg(unix)]
    {
        // Do not canonicalize /proc/PID/root: its printable target loses the mount namespace.
        let root_file = OpenOptions::new()
            .read(true)
            .custom_flags(libc::O_DIRECTORY | libc::O_NONBLOCK | libc::O_CLOEXEC)
            .open(root)
            .map_err(|e| format!("unavailable: namespace root: {e}"))?;
        let mut file = open_rooted_file(&root_file, path)?;
        reject_virtual_source(&file)?;
        let before = file
            .metadata()
            .map_err(|e| format!("unavailable: metadata: {e}"))?;
        if !before.is_file() {
            return Err("rejected: source is not a regular file".into());
        }
        if before.len() > MAX_FILE_BYTES as u64 {
            return Err("too_large: source exceeds 64 KiB".into());
        }
        let id = identity(&before);
        let mut bytes = Vec::with_capacity(before.len() as usize);
        (&mut file)
            .take((MAX_FILE_BYTES + 1) as u64)
            .read_to_end(&mut bytes)
            .map_err(|e| format!("unavailable: read source: {e}"))?;
        if bytes.len() > MAX_FILE_BYTES {
            return Err("too_large: source grew past 64 KiB".into());
        }
        let after = file
            .metadata()
            .map_err(|e| format!("unavailable: metadata recheck: {e}"))?;
        let named = open_rooted_file(&root_file, path)?
            .metadata()
            .map_err(|e| format!("changed: source name: {e}"))?;
        if id != identity(&after) || id != identity(&named) || bytes.len() as u64 != id.size {
            return Err("changed: source changed during snapshot".into());
        }
        Ok((bytes, id))
    }
}
struct Reader {
    root: PathBuf,
    total: usize,
    sources: Vec<Source>,
    cache: BTreeMap<PathBuf, Result<(String, String), String>>,
}
impl SnapshotReader for Reader {
    fn read_script(&mut self, path: &Path) -> Result<(String, String), String> {
        if let Some(cached) = self.cache.get(path) {
            return cached.clone();
        }
        if self.cache.len() >= MAX_FILES {
            return Err("source file count exceeds 32".into());
        }
        let result: Result<(String, String), String> = (|| {
            let (bytes, id) = read_snapshot(&self.root, path)?;
            if self.total + bytes.len() > MAX_TOTAL_BYTES {
                return Err("too_large: total source bytes exceed 256 KiB".into());
            }
            self.total += bytes.len();
            let digest = sha256::digest(bytes.as_slice());
            let text = String::from_utf8(bytes)
                .map_err(|_| "invalid_utf8: source is not UTF-8".to_string())?;
            if text.contains('\0') {
                return Err("rejected: NUL in script source".into());
            }
            let label = path.to_string_lossy().into_owned();
            self.sources.push(Source {
                path: label.clone(),
                kind: "script".into(),
                digest,
                text: Some(text.clone()),
                status: "ok".into(),
                bytes: text.len(),
                identity: Some(id),
                root: Some(self.root.to_string_lossy().into_owned()),
            });
            Ok((label, text))
        })();
        if let Err(error) = &result {
            let status = error
                .split(':')
                .next()
                .filter(|s| {
                    matches!(
                        *s,
                        "unavailable" | "changed" | "too_large" | "rejected" | "invalid_utf8"
                    )
                })
                .unwrap_or("unavailable");
            self.sources.push(Source {
                path: path.to_string_lossy().into_owned(),
                kind: "script".into(),
                digest: String::new(),
                text: None,
                status: status.into(),
                bytes: 0,
                identity: None,
                root: Some(self.root.to_string_lossy().into_owned()),
            });
        }
        self.cache.insert(path.to_path_buf(), result.clone());
        result
    }
}
fn validate_root(root: &Path) -> Result<(), String> {
    #[cfg(unix)]
    {
        let file = OpenOptions::new()
            .read(true)
            .custom_flags(libc::O_DIRECTORY | libc::O_NONBLOCK | libc::O_CLOEXEC)
            .open(root)
            .map_err(|e| format!("namespace root unavailable: {e}"))?;
        if !file.metadata().map_err(|e| e.to_string())?.is_dir() {
            return Err("namespace root is not a directory".into());
        }
        Ok(())
    }
    #[cfg(not(unix))]
    {
        let _ = root;
        Err("namespace root inspection requires Unix".into())
    }
}
pub fn analyze(invocation: &Invocation, cwd: &Path) -> Report {
    analyze_in_root(invocation, cwd, Path::new("/"))
}
pub fn analyze_in_root(invocation: &Invocation, cwd: &Path, root: &Path) -> Report {
    let mut reader = Reader {
        root: root.to_path_buf(),
        total: 0,
        sources: Vec::new(),
        cache: BTreeMap::new(),
    };
    let (label, content) = match invocation {
        Invocation::Command(text) => ("<command>", text.clone()),
        Invocation::Exec { program, args } => (
            "<exec>",
            serde_json::json!({"program":program,"args":args}).to_string(),
        ),
    };
    reader.total = content.len();
    reader.sources.push(Source {
        path: label.into(),
        kind: "invocation".into(),
        digest: sha256::digest(content.as_bytes()),
        text: Some(content.clone()),
        status: "ok".into(),
        bytes: content.len(),
        identity: None,
        root: Some(root.to_string_lossy().into_owned()),
    });
    let input_bytes = match invocation {
        Invocation::Command(text) => text.len(),
        Invocation::Exec { program, args } => {
            program.len() + args.iter().map(String::len).sum::<usize>()
        }
    };
    if input_bytes > MAX_FILE_BYTES {
        let mut report = Report::default();
        report.incomplete("invocation exceeds 64 KiB");
        report.sources = reader.sources;
        report.finish();
        return report;
    }
    let mut report = analysis::analyze(invocation, cwd, &mut reader);
    report.sources = reader.sources;
    if let Err(error) = validate_root(root) {
        report.incomplete(error);
    }
    if let Err(error) = verify_sources(&report) {
        report.incomplete(error);
    }
    report.finish();
    report
}
/// Reopen via the same namespace root and compare inode metadata AND captured bytes.
/// This detects change but does not make later shell execution immutable.
pub fn verify_sources(report: &Report) -> Result<(), String> {
    for source in &report.sources {
        if source.status != "ok" {
            return Err(format!("source unavailable: {}", source.path));
        }
        let Some(expected) = &source.identity else {
            if source.path != "<command>" && source.path != "<exec>" {
                return Err("source has no stable identity".into());
            }
            if let Some(root) = source.root.as_deref() {
                validate_root(Path::new(root))?;
            }
            let text = source.text.as_ref().ok_or("inline source text missing")?;
            if sha256::digest(text.as_bytes()) != source.digest {
                return Err("inline source hash mismatch".into());
            }
            continue;
        };
        let root = source
            .root
            .as_deref()
            .ok_or("source namespace root is missing")?;
        let (bytes, current) = read_snapshot(Path::new(root), Path::new(&source.path))?;
        if &current != expected || sha256::digest(bytes.as_slice()) != source.digest {
            return Err(format!("source changed: {}", source.path));
        }
    }
    Ok(())
}
