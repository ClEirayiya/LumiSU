//! Script execution review. This is a pre-execution gate, not a shell sandbox.
//! All emitted reports keep proven effects separate from incomplete analysis.
pub mod analysis;
pub mod collector;
pub(crate) mod kernel;
pub mod launcher;
pub mod model;
pub(crate) mod packages;
pub(crate) mod process;
pub(crate) mod store;

use std::fs::{self, OpenOptions};
use std::io::Read;
use std::os::fd::AsRawFd;
use std::os::unix::fs::{MetadataExt, OpenOptionsExt};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, ensure};
use model::{Invocation, Report};
use serde_json::{Value, json};
use store::Store;

const ROOT: &str = "/data/adb/csu/script-review";
static ACTIVE: AtomicUsize = AtomicUsize::new(0);

fn database_root() -> Result<&'static Path> {
    ensure!(
        unsafe { libc::geteuid() } == 0,
        "script review control requires root"
    );
    let parent = Path::new("/data/adb/csu");
    fs::create_dir_all(parent)?;
    let m = fs::symlink_metadata(parent)?;
    ensure!(
        m.is_dir() && !m.file_type().is_symlink() && m.uid() == 0 && m.mode() & 0o022 == 0,
        "unsafe script review parent"
    );
    Ok(Path::new(ROOT))
}

fn database() -> Result<Store> {
    Store::open(database_root()?)
}

fn settings_database() -> Result<Store> {
    Store::open_settings(database_root()?)
}

fn disable_and_verify_with(
    timeout: u64,
    disable: impl FnOnce(u64) -> Result<()>,
    status: impl FnOnce() -> Result<kernel::Status>,
) -> Result<()> {
    // Always send the disable command. A failed preliminary STATUS is not proof
    // that the running gate is absent, and must never skip the user's off request.
    disable(timeout).context("script review saved as off, but disabling the kernel gate failed")?;
    let measured =
        status().context("script review saved as off, but kernel closure could not be verified")?;
    ensure!(
        measured.enabled == 0,
        "script review saved as off, but the kernel gate is still enabled"
    );
    Ok(())
}

fn disable_and_verify(timeout: u64) -> Result<()> {
    disable_and_verify_with(timeout, |t| kernel::configure(false, t), kernel::status)
}

fn boot_id() -> Result<String> {
    Ok(fs::read_to_string("/proc/sys/kernel/random/boot_id")?
        .trim()
        .to_owned())
}

fn identity_digest(
    invocation: &Invocation,
    cwd: &Path,
    report: &Report,
    uid: Option<u32>,
) -> String {
    let entry = invocation_json(invocation, cwd, "identity");
    let sources: Vec<Value> = report
        .sources
        .iter()
        .map(|s| json!({"path":s.path,"digest":s.digest,"status":s.status}))
        .collect();
    sha256::digest(json!({"uid":uid,"execution":entry,"sources":sources}).to_string())
}

fn invocation_json(invocation: &Invocation, cwd: &Path, entry: &str) -> Value {
    match invocation {
        Invocation::Command(command) => {
            json!({"program":"shell","args":["-c",command],"cwd":cwd.to_string_lossy(),"entry":entry})
        }
        Invocation::Exec { program, args } => {
            json!({"program":program,"args":args,"cwd":cwd.to_string_lossy(),"entry":entry})
        }
    }
}

fn request_json(
    invocation: &Invocation,
    cwd: &Path,
    source: &process::ProcessSource,
    report: &Report,
    settings: &Value,
    entry: &str,
) -> Result<Value> {
    let t = store::now();
    Ok(
        json!({"schema":1,"created_at":t,"expires_at":t+settings["timeout_secs"].as_u64().unwrap_or(store::DEFAULT_TIMEOUT),
        "boot_id":boot_id()?,"digest":identity_digest(invocation,cwd,report,source.origin_uid.or(source.uid)),
        "source":source.to_json(),"execution":invocation_json(invocation,cwd,entry),"report":report.to_json(),
        "direct_confirm":settings["direct_confirm"].as_bool().unwrap_or(false),
        "disabled_epoch":settings["disabled_epoch"].as_u64().unwrap_or(0),"status":"pending"}),
    )
}

fn content_json(report: &Report) -> Value {
    Value::Array(report.sources.iter().map(|s|json!({"path":s.path,"kind":s.kind,"digest":s.digest,"status":s.status,"bytes":s.bytes,"text":s.text})).collect())
}

/// One start command and the program that runs it, so the launch can be observed
/// instead of vanishing into a null stdio. The program is started directly: `cmd` is
/// native, and an intermediate shell would be another execution this gate has to review.
pub(crate) struct PromptLaunch {
    pub(crate) program: &'static str,
    pub(crate) args: Vec<String>,
}

/// Commands that put the review card on screen, in order.
///
/// `start-activity` has no `--activity-new-task` option: it rejects the whole command
/// with "Unknown option", so the card never opened and every request that needed a
/// person ran into the timeout. NEW_TASK | RESET_TASK_IF_NEEDED travel in
/// `-f 0x10200000`. `am` is the long-standing fallback if `cmd` is missing or refuses.
pub(crate) fn prompt_launches(id: &str, uid: Option<u32>) -> Vec<PromptLaunch> {
    let component = format!(
        "{}/.ui.screen.scriptreview.ScriptReviewActivity",
        crate::defs::DEFAULT_PACKAGE_NAME
    );
    let user = uid.map_or(0, |u| u / 100_000).to_string();
    let cmd_args = vec![
        "activity".to_string(),
        "start-activity".to_string(),
        "--user".to_string(),
        user,
        "-n".to_string(),
        component.clone(),
        "--es".to_string(),
        "request_id".to_string(),
        id.to_string(),
        "-f".to_string(),
        "0x10200000".to_string(),
    ];
    let am_args = vec![
        "start".to_string(),
        "-n".to_string(),
        component,
        "--es".to_string(),
        "request_id".to_string(),
        id.to_string(),
        "--activity-single-top".to_string(),
        "--activity-exclude-from-recents".to_string(),
        "-f".to_string(),
        "0x10200000".to_string(),
    ];
    vec![
        PromptLaunch {
            program: "/system/bin/cmd",
            args: cmd_args,
        },
        PromptLaunch {
            program: "/system/bin/am",
            args: am_args,
        },
    ]
}

/// Start one program and decide from its own answer whether the card got taken. A
/// refused start prints an error to stdout or stderr and can still exit 0, so both
/// the status and the text count; the failure is logged here because a manager that
/// never showed the card must not look like an owner who never answered.
fn launch_activity(
    program: &str,
    args: &[String],
    id: &str,
    cancelled: &impl Fn() -> bool,
) -> bool {
    let output = match launcher::output(
        Command::new(program).args(args),
        Duration::from_secs(3),
        cancelled,
    ) {
        Ok(output) => output,
        Err(error) => {
            log::warn!("could not run {program} to show script review request {id}: {error}");
            return false;
        }
    };
    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    let detail = format!("{} {}", stdout.trim(), stderr.trim());
    let detail = detail.trim();
    let refused = detail.contains("Error type")
        || detail.contains("Exception occurred")
        || detail.contains("Error:")
        || detail.to_ascii_lowercase().contains("unknown option");
    if output.status.success() && !refused {
        log::info!("asked the manager to show script review request {id} through {program}");
        true
    } else {
        log::warn!(
            "{program} did not show script review request {id}: {}: {detail}",
            output.status
        );
        false
    }
}

fn show_prompt(id: &str, uid: Option<u32>, cancelled: impl Fn() -> bool) {
    for launch in prompt_launches(id, uid) {
        if cancelled() || launch_activity(launch.program, &launch.args, id, &cancelled) {
            return;
        }
    }
}

fn annotate_incomplete(report: &mut Report, reason: String) {
    report.incomplete(reason);
    // Keep proven high/critical effects; incomplete low-risk summaries become unknown.
    report.finish();
}

fn verify_captured_sources(report: &Report) -> Result<(), String> {
    // Unknown sources require an explicit acknowledgement, not a fabricated safe verdict.
    // Still reject any change to bytes that WERE captured and shown to the owner.
    let mut captured = report.clone();
    captured.sources.retain(|source| source.status == "ok");
    collector::verify_sources(&captured)
}

/// Strategy decoding for raw settings payloads and direct host tests. The store
/// always normalizes strategy; an unrecognized value fails closed to strict.
fn strategy_of(settings: &Value) -> &str {
    match settings.get("strategy").and_then(Value::as_str) {
        Some(s @ ("off" | "observe" | "smart" | "strict")) => s,
        Some(_) => "strict",
        None => match settings["enabled"].as_bool() {
            Some(false) => "off",
            Some(true) if settings["auto_allow_safe"].as_bool() == Some(false) => "strict",
            Some(true) => "smart",
            None => "strict",
        },
    }
}

/// Off, observe and smart never deny: off returns immediately, observe and smart
/// record and let the call through. Explicit per-source deny policies still win.
fn bypasses_blocking(settings: &Value) -> bool {
    matches!(strategy_of(settings), "off" | "observe" | "smart")
}

struct ReviewDecision {
    allowed_request: Option<Value>,
    temporary_seconds: Option<u64>,
    verify_sources: bool,
}

impl ReviewDecision {
    fn denied() -> Self {
        Self {
            allowed_request: None,
            temporary_seconds: None,
            verify_sources: true,
        }
    }
    fn approved(request: Value, temporary_seconds: Option<u64>) -> Self {
        Self {
            allowed_request: Some(request),
            temporary_seconds,
            verify_sources: true,
        }
    }
    /// Used by off/observe: the call runs without a user decision, so sources
    /// captured for the report are informational and never re-checked at handoff.
    fn approved_unverified(request: Value) -> Self {
        Self {
            allowed_request: Some(request),
            temporary_seconds: None,
            verify_sources: false,
        }
    }
}

fn ask(db: &Store, request: Value, report: &Report, settings: &Value) -> Result<ReviewDecision> {
    let strategy = strategy_of(settings);
    if strategy == "off" {
        // The gate is not armed: pass through without publishing or recording.
        return Ok(ReviewDecision::approved_unverified(request));
    }
    let uid = request["source"]["uid"].as_u64();
    let digest = request["digest"]
        .as_str()
        .context("missing review digest")?
        .to_owned();
    // Manager process protection: every execution that originates from the
    // manager app is exempt in every strategy, before source policies and
    // before any prompt, so the manager UI, the security center and the
    // manager's own root shell commands keep working under strict review.
    if let Some(u) = uid
        && packages::is_manager_uid(u32::try_from(u).unwrap_or(0))
    {
        let id = db.publish(request, &content_json(report))?;
        let pending = db.request(&id)?;
        db.finish(&id, "allow", "manager_protected_handoff_unconfirmed")?;
        return Ok(ReviewDecision::approved_unverified(pending));
    }
    let denied = db.denied_source(uid)?;
    let id = db.publish(request, &content_json(report))?;
    if denied {
        db.finish(&id, "deny", "source_policy_denied")?;
        return Ok(ReviewDecision::denied());
    }
    // Root-authorization whitelist: system-installed apps and explicitly
    // whitelisted uids never wait on an interactive decision. Their executions
    // are still recorded so the owner can audit what ran.
    if let Some(u) = uid {
        let appid = u32::try_from(u).unwrap_or(0);
        // Entries are appids, so one entry covers the app in every user profile
        // (10123 and 1010123 are the same package).
        let in_list = settings["allowlist"].as_array().is_some_and(|a| {
            a.iter()
                .any(|x| x.as_u64().is_some_and(|v| v % 100_000 == u % 100_000))
        });
        if in_list
            || (settings["allow_system"].as_bool().unwrap_or(true)
                && packages::is_system_uid(appid))
        {
            let pending = db.request(&id)?;
            db.finish(&id, "allow", "whitelist_bypass_handoff_unconfirmed")?;
            return Ok(ReviewDecision::approved_unverified(pending));
        }
    }
    // Off, observe and smart never stop a script from starting: the script-level
    // classification is advisory, and the runtime behaviour guard is what asks or
    // refuses the actual partition access, module load or restart. Strict is the one
    // strategy that pauses a script before its first instruction; it does not reuse
    // temporary grants either.
    if matches!(strategy, "observe" | "smart") {
        let pending = db.request(&id)?;
        let outcome = if strategy == "observe" {
            "observe_logged_handoff_unconfirmed"
        } else {
            "smart_logged_handoff_unconfirmed"
        };
        db.finish(&id, "allow", outcome)?;
        return Ok(ReviewDecision::approved_unverified(pending));
    }
    show_prompt(&id, uid.and_then(|u| u32::try_from(u).ok()), || {
        db.settings().map_or(true, |current| {
            strategy_of(&current) == "off"
                || current["disabled_epoch"].as_u64().unwrap_or(0)
                    != settings["disabled_epoch"].as_u64().unwrap_or(0)
        })
    });
    let deadline = Duration::from_secs(
        settings["timeout_secs"]
            .as_u64()
            .unwrap_or(store::DEFAULT_TIMEOUT),
    );
    let begin = Instant::now();
    loop {
        // Serialize a published answer with configuration changes and finishing.
        let lock = db.lock_settings()?;
        let pending = db.request(&id)?;
        if begin.elapsed() >= deadline
            || pending["expires_at"]
                .as_u64()
                .is_none_or(|time| time <= store::now())
            || pending["boot_id"].as_str() != Some(boot_id()?.as_str())
            || !process::request_process_alive(&pending)
        {
            db.finish(&id, "deny", "expired_or_process_exited")?;
            return Ok(ReviewDecision::denied());
        }
        if let Some(answer) = db.decision(&id)? {
            let choice = answer["choice"].as_str().unwrap_or("deny");
            if answer["digest"].as_str() != Some(&digest)
                || !matches!(choice, "allow" | "temporary")
            {
                db.finish(&id, "deny", "user_denied")?;
                return Ok(ReviewDecision::denied());
            }
            if verify_captured_sources(report).is_err() {
                db.finish(&id, "deny", "sources_changed")?;
                return Ok(ReviewDecision::denied());
            }
            let temporary_seconds =
                (choice == "temporary").then(|| answer["seconds"].as_u64().unwrap_or(300));
            // All fallible audit work must finish before either exec handoff or a grant.
            db.finish(&id, choice, "consent_recorded_handoff_unconfirmed")?;
            return Ok(ReviewDecision::approved(pending, temporary_seconds));
        }
        let current = db.settings()?;
        if strategy_of(&current) == "off"
            || current["disabled_epoch"].as_u64().unwrap_or(0)
                != pending["disabled_epoch"].as_u64().unwrap_or(0)
        {
            // Prior explicit answers won above. The per-config epoch remembers
            // an Off transition even when it is followed immediately by On.
            db.finish(&id, "allow", "disabled_during_wait_handoff_unconfirmed")?;
            return Ok(ReviewDecision::approved_unverified(pending));
        }
        drop(lock);
        std::thread::sleep(Duration::from_millis(100));
    }
}

fn complete_decision(
    db: &Store,
    decision: ReviewDecision,
    report: &Report,
    handoff: impl FnOnce(bool) -> Result<()>,
) -> Result<bool> {
    let Some(request) = decision.allowed_request else {
        handoff(false)?;
        return Ok(false);
    };
    // Source verification and identity reads can take time. Expiry is checked last,
    // immediately before handoff, including the fallback without a kernel deadline.
    if decision.verify_sources {
        verify_captured_sources(report).map_err(anyhow::Error::msg)?;
    }
    ensure!(
        process::request_process_alive(&request),
        "process changed before handoff"
    );
    ensure!(
        request["boot_id"].as_str() == Some(boot_id()?.as_str()),
        "boot changed before handoff"
    );
    ensure!(
        request["expires_at"]
            .as_u64()
            .is_some_and(|t| t > store::now()),
        "request expired before handoff"
    );
    handoff(true)?;
    // An accepted handoff cannot be rolled back. A subsequent grant failure means
    // one execution only, not a retroactive denial. No grant is visible before ACK.
    if let Some(seconds) = decision.temporary_seconds {
        match db.grant(&request, seconds) {
            Ok(store::Publication::Durable) => {}
            Ok(store::Publication::PublishedButNotDurable(error)) => {
                log::warn!("temporary grant published, but durability is unconfirmed: {error}");
            }
            Err(error) => {
                log::warn!(
                    "execution handoff accepted; temporary grant was not published: {error}"
                );
            }
        }
    }
    Ok(true)
}

/// Used on older kernels only. The actual argv vector, not a joined log string, is reviewed.
pub fn before_su_exec(program: &str, args: &[String]) -> Result<()> {
    if args.is_empty()
        && matches!(
            Path::new(program).file_name().and_then(|v| v.to_str()),
            Some("sh" | "bash" | "mksh" | "ash" | "zsh")
        )
    {
        return Ok(());
    }
    // Reconcile a saved off request even if an older live gate is still armed.
    // Without that repair a dead broker could reject su before saved off is read.
    if let Ok(status) = kernel::status()
        && status.enabled != 0
    {
        let db = settings_database()?;
        let _lock = db.lock_settings()?;
        let settings = db.settings()?;
        if settings["enabled"] == false {
            disable_and_verify(
                settings["timeout_secs"]
                    .as_u64()
                    .unwrap_or(store::DEFAULT_TIMEOUT),
            )?;
            return Ok(());
        }
        ensure!(
            status.broker_online != 0,
            "script review broker is unavailable; execution remains blocked"
        );
        return Ok(());
    }
    let source = process::capture(std::process::id(), None);
    if !source.external() {
        return Ok(());
    }
    let Some((db, settings)) = Store::open_for_su(database_root()?)? else {
        return Ok(());
    };
    let cwd = std::env::current_dir()?;
    let invocation = Invocation::Exec {
        program: program.to_owned(),
        args: args.to_vec(),
    };
    let mut report = collector::analyze(&invocation, &cwd);
    if !source.complete {
        annotate_incomplete(
            &mut report,
            "Process origin could not be fully verified".into(),
        );
    }
    let request = request_json(
        &invocation,
        &cwd,
        &source,
        &report,
        &settings,
        "su_fallback",
    )?;
    let decision = ask(&db, request, &report, &settings)?;
    ensure!(
        complete_decision(&db, decision, &report, |_| Ok(()))?,
        "script execution denied before exec"
    );
    Ok(())
}

fn review_kernel(capture: kernel::Captured) -> Result<()> {
    let db = database()?;
    let settings = db.settings()?;
    let root = PathBuf::from(format!("/proc/{}/root", capture.source.pid));
    let mut report = collector::analyze_in_root(&capture.invocation, &capture.cwd, &root);
    for limit in capture.limitations {
        annotate_incomplete(&mut report, limit);
    }
    let mut request = request_json(
        &capture.invocation,
        &capture.cwd,
        &capture.source,
        &report,
        &settings,
        "kernel_exec",
    )?;
    let left = capture
        .deadline
        .saturating_duration_since(Instant::now())
        .as_secs();
    if left == 0 {
        // A deadline that already elapsed cannot be extended; observe/off still
        // answer allow so a slow analysis never blocks those strategies.
        return kernel::answer(capture.id, bypasses_blocking(&settings));
    }
    request["expires_at"] = json!(store::now() + left);
    request["kernel"] = capture.kernel_metadata;
    let decision = ask(&db, request, &report, &settings)?;
    complete_decision(&db, decision, &report, |allow| {
        ensure!(
            !allow || Instant::now() < capture.deadline,
            "kernel request expired before handoff"
        );
        kernel::answer(capture.id, allow)
    })
    .map(|_| ())
}

pub fn run_daemon() -> Result<()> {
    let db = database()?;
    let path = Path::new(ROOT).join("broker.lock");
    let lock = OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .mode(0o600)
        .custom_flags(libc::O_NOFOLLOW)
        .open(path)?;
    ensure!(
        unsafe { libc::flock(lock.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) } == 0,
        "script review broker already active"
    );
    db.sweep()?;
    // Do not inherit the lifetime of the spawning init boot-completed child or
    // the Manager root shell: both can tear down their process group/cgroup.
    #[cfg(target_os = "android")]
    crate::utils::daemonize_with(true, || Ok::<(), anyhow::Error>(()))?;
    let result = run_daemon_loop(&db);
    if let Err(error) = &result {
        // Best effort on kernels without the broker-exit tracepoint disarm.
        let _ = kernel::configure(false, store::DEFAULT_TIMEOUT);
        log::warn!("script review broker stopped: {error:#}");
    }
    drop(lock);
    result
}

fn run_daemon_loop(db: &Store) -> Result<()> {
    let mut applied = None;
    loop {
        let settings = {
            // The setter holds this same lock through disable + readback, so a
            // broker cannot re-arm the gate from a settings snapshot read before off.
            let _lock = db.lock_settings()?;
            let settings = db.settings()?;
            let desired = (
                settings["enabled"].as_bool().unwrap_or(false),
                settings["timeout_secs"]
                    .as_u64()
                    .unwrap_or(store::DEFAULT_TIMEOUT),
            );
            if applied != Some(desired) {
                kernel::configure(desired.0, desired.1)?;
                applied = Some(desired);
            }
            settings
        };
        if settings["enabled"] == true {
            while ACTIVE.load(Ordering::SeqCst) < 32 {
                let polled = match kernel::poll() {
                    Ok(polled) => polled,
                    Err(error) => {
                        // Off clears broker ownership. That normal transition can
                        // race a poll outside settings.lock; it is not a dead daemon.
                        let _lock = db.lock_settings()?;
                        let latest = db.settings()?;
                        if latest["enabled"] == false
                            || kernel::status().is_ok_and(|status| status.enabled == 0)
                        {
                            applied = None;
                            break;
                        }
                        return Err(error);
                    }
                };
                let Some(capture) = polled else {
                    break;
                };
                ACTIVE.fetch_add(1, Ordering::SeqCst);
                let id = capture.id;
                let started = std::thread::Builder::new()
                    .name("script-review".into())
                    .spawn(move || {
                        if let Err(error) = review_kernel(capture) {
                            // Off/observe must never block because the broker failed; other
                            // strategies keep the fail-closed deny.
                            let allow = database()
                                .ok()
                                .and_then(|db| db.settings().ok())
                                .is_some_and(|s| bypasses_blocking(&s));
                            let _ = kernel::answer(id, allow);
                            if allow {
                                log::warn!(
                                    "script review allowed after broker error in observe/off mode: {error}"
                                );
                            } else {
                                log::warn!("script review denied after broker error: {error}");
                            }
                        }
                        ACTIVE.fetch_sub(1, Ordering::SeqCst);
                    });
                if started.is_err() {
                    ACTIVE.fetch_sub(1, Ordering::SeqCst);
                    let _ = kernel::answer(id, bypasses_blocking(&settings));
                }
            }
        }
        std::thread::sleep(Duration::from_millis(100));
    }
}
fn broker_start_error(log: &Path, fallback: &str) -> anyhow::Error {
    let mut bytes = Vec::new();
    if let Ok(file) = fs::File::open(log) {
        let _ = file.take(2048).read_to_end(&mut bytes);
    }
    let detail = String::from_utf8_lossy(&bytes);
    let detail = detail.trim();
    anyhow::anyhow!(
        "script review broker failed to start: {}",
        if detail.is_empty() { fallback } else { detail }
    )
}

pub fn ensure_daemon() -> Result<()> {
    let settings = database()?.settings()?;
    if settings["enabled"] == false {
        return Ok(());
    }
    // An old kernel uses the explicit su fallback and does not need a resident broker.
    if kernel::status().is_err() {
        return Ok(());
    }
    // A broker may already hold the lock and be applying a just-saved setting.
    for _ in 0..5 {
        if kernel::status().is_ok_and(|s| s.broker_online != 0) {
            return Ok(());
        }
        std::thread::sleep(Duration::from_millis(100));
    }
    let log_path = Path::new(ROOT).join("broker-start.log");
    let log = OpenOptions::new()
        .write(true)
        .create(true)
        .truncate(true)
        .mode(0o600)
        .custom_flags(libc::O_NOFOLLOW)
        .open(&log_path)?;
    let exe = std::env::current_exe()?;
    let mut child = Command::new(exe)
        .args(["script-review", "daemon"])
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::from(log))
        .spawn()?;
    let mut exited_ok = false;
    for _ in 0..50 {
        if kernel::status().is_ok_and(|s| s.broker_online != 0) {
            return Ok(());
        }
        if !exited_ok && let Some(status) = child.try_wait()? {
            if !status.success() {
                let reason = format!("daemon exited before kernel registration: {status}");
                return Err(broker_start_error(&log_path, &reason));
            }
            // A detached daemon's intermediate parent exits 0 after spawning it.
            exited_ok = true;
        }
        std::thread::sleep(Duration::from_millis(100));
    }
    if kernel::status().is_ok_and(|s| s.broker_online != 0) {
        return Ok(());
    }
    if !exited_ok {
        let _ = child.kill();
    }
    let _ = child.wait();
    Err(broker_start_error(
        &log_path,
        "timed out waiting for kernel registration",
    ))
}

/// Reconcile the saved request with the actual kernel broker and return measured state.
pub fn ensure() -> Result<Value> {
    let db = settings_database()?;
    let enabled = {
        let _lock = db.lock_settings()?;
        let settings = db.settings()?;
        let enabled = settings["enabled"] == true;
        if !enabled {
            disable_and_verify(
                settings["timeout_secs"]
                    .as_u64()
                    .unwrap_or(store::DEFAULT_TIMEOUT),
            )?;
        }
        enabled
    };
    if enabled {
        ensure_daemon()?;
    }
    config()
}

pub fn config() -> Result<Value> {
    let db = settings_database()?;
    let mut v = db.config()?;
    if let Ok(s) = kernel::status() {
        v["kernel_supported"] = json!(true);
        v["kernel_active"] = json!(s.enabled != 0 && s.broker_online != 0);
        v["kernel_enabled"] = json!(s.enabled != 0);
        v["kernel_detail"] = json!(format!(
            "ABI {}: broker={}, pending={}/{}, coverage_flags={}",
            s.version, s.broker_online, s.pending, s.capacity, s.coverage_flags
        ));
    } else {
        v["kernel_enabled"] = Value::Null;
        v["kernel_supported"] = json!(false);
        v["kernel_active"] = json!(false);
        v["kernel_detail"] = json!(
            "Kernel script-review ABI is unavailable; only the su command fallback is available"
        );
    }
    v["coverage"] = json!(kernel::coverage());
    v["limitations"] = json!(kernel::limitations());
    v["settings_error"] = Value::Null;
    Ok(v)
}
pub fn pending() -> Result<Value> {
    Ok(json!(database()?.pending()?))
}
pub fn show(id: &str) -> Result<Value> {
    database()?.request(id)
}
pub fn content(id: &str) -> Result<Value> {
    database()?.content(id)
}
pub fn answer(id: &str, choice: &str, digest: &str, seconds: u64, ack: bool) -> Result<()> {
    database()?.answer(id, choice, digest, seconds, ack)
}
pub fn history() -> Result<Value> {
    Ok(json!(database()?.history()?))
}
pub fn grants() -> Result<Value> {
    Ok(json!(database()?.grants()?))
}
pub fn revoke(id: &str) -> Result<()> {
    database()?.revoke(id)
}
pub fn source_policy(uid: u32, policy: &str) -> Result<()> {
    database()?.source_policy(uid, policy)
}
pub fn configure(fields: &[String]) -> Result<Value> {
    let db = settings_database()?;
    let enabled = {
        let _lock = db.lock_settings()?;
        db.update_locked(fields)?;
        let settings = db.settings()?;
        let enabled = settings["enabled"] == true;
        if !enabled {
            disable_and_verify(
                settings["timeout_secs"]
                    .as_u64()
                    .unwrap_or(store::DEFAULT_TIMEOUT),
            )?;
        }
        enabled
    };
    // Startup needs the lock to read and install the new configuration itself.
    if enabled {
        ensure_daemon()?;
    }
    config()
}

/// Root-private local inspection command. It never evaluates the command.
pub fn inspect(command: &str) -> Result<Value> {
    let report = collector::analyze(
        &Invocation::Command(command.to_owned()),
        &std::env::current_dir()?,
    );
    Ok(report.to_json())
}

#[cfg(test)]
mod gate_tests {
    use super::*;
    use std::os::unix::fs::PermissionsExt;

    fn fixture() -> (tempfile::TempDir, Store, Report, Value, Value) {
        fixture_for_uid(10123)
    }
    fn fixture_for_uid(origin: u32) -> (tempfile::TempDir, Store, Report, Value, Value) {
        let dir = tempfile::tempdir().unwrap();
        fs::set_permissions(dir.path(), fs::Permissions::from_mode(0o700)).unwrap();
        let db = Store::open(dir.path()).unwrap();
        db.update(&["strategy=strict".into()]).unwrap();
        let invocation = Invocation::Command("echo ordinary query".into());
        let report = collector::analyze(&invocation, dir.path());
        let source = process::capture(std::process::id(), Some(origin));
        let settings =
            json!({"enabled":true,"direct_confirm":false,"timeout_secs":5,"auto_allow_safe":false});
        let request = request_json(
            &invocation,
            dir.path(),
            &source,
            &report,
            &settings,
            "host_fixture",
        )
        .unwrap();
        (dir, db, report, request, settings)
    }
    fn submit_fixture(
        db: &Store,
        request: Value,
        report: &Report,
        settings: &Value,
    ) -> Result<bool> {
        let decision = ask(db, request, report, settings)?;
        complete_decision(db, decision, report, |_| Ok(()))
    }
    fn waiting_request(db: &Store) -> (String, String) {
        for _ in 0..100 {
            if let Some(request) = db.pending().unwrap().first() {
                return (
                    request["id"].as_str().unwrap().to_owned(),
                    request["digest"].as_str().unwrap().to_owned(),
                );
            }
            std::thread::sleep(Duration::from_millis(10));
        }
        panic!("gate did not publish its request");
    }
    fn temporary_decision(
        db: &Store,
        report: &Report,
        request: Value,
        settings: &Value,
    ) -> ReviewDecision {
        let worker_db = db.clone();
        let worker_report = report.clone();
        let worker_settings = settings.clone();
        let worker =
            std::thread::spawn(move || ask(&worker_db, request, &worker_report, &worker_settings));
        let (id, digest) = waiting_request(db);
        db.answer(&id, "temporary", &digest, 60, false).unwrap();
        worker.join().unwrap().unwrap()
    }
    #[test]
    fn disabling_releases_a_pending_strict_request_without_a_grant() {
        let (_dir, db, report, request, settings) = fixture();
        let worker_db = db.clone();
        let worker =
            std::thread::spawn(move || submit_fixture(&worker_db, request, &report, &settings));
        let _ = waiting_request(&db);
        let switched = Instant::now();
        db.update(&["strategy=off".into()]).unwrap();
        assert!(worker.join().unwrap().unwrap());
        assert!(switched.elapsed() < Duration::from_secs(2));
        assert!(db.pending().unwrap().is_empty());
        assert!(db.grants().unwrap().is_empty());
        assert_eq!(
            db.history().unwrap()[0]["outcome"],
            "disabled_during_wait_handoff_unconfirmed"
        );
    }

    #[test]
    fn quick_off_then_on_still_releases_the_old_fallback_wait() {
        let (_dir, db, report, request, settings) = fixture();
        let worker_db = db.clone();
        let worker =
            std::thread::spawn(move || submit_fixture(&worker_db, request, &report, &settings));
        let _ = waiting_request(&db);
        db.update(&["strategy=off".into()]).unwrap();
        db.update(&["strategy=strict".into()]).unwrap();
        assert!(worker.join().unwrap().unwrap());
        assert_eq!(db.settings().unwrap()["strategy"], "strict");
        assert_eq!(db.settings().unwrap()["disabled_epoch"], 1);
        assert_eq!(
            db.history().unwrap()[0]["outcome"],
            "disabled_during_wait_handoff_unconfirmed"
        );
    }

    #[test]
    fn published_deny_is_not_overwritten_by_off() {
        let (_dir, db, report, request, settings) = fixture();
        let worker_db = db.clone();
        let worker =
            std::thread::spawn(move || submit_fixture(&worker_db, request, &report, &settings));
        let (id, digest) = waiting_request(&db);
        db.answer(&id, "deny", &digest, 0, false).unwrap();
        db.update(&["strategy=off".into()]).unwrap();
        assert!(!worker.join().unwrap().unwrap());
        assert_eq!(db.history().unwrap()[0]["outcome"], "user_denied");
    }

    #[test]
    fn off_invalidates_late_answers_even_after_reenabling() {
        let (_dir, db, report, request, _settings) = fixture();
        let digest = request["digest"].as_str().unwrap().to_owned();
        let id = db.publish(request, &content_json(&report)).unwrap();
        db.update(&["strategy=off".into()]).unwrap();
        assert!(db.answer(&id, "deny", &digest, 0, false).is_err());
        assert!(db.answer(&id, "temporary", &digest, 30, false).is_err());
        assert!(db.decision(&id).unwrap().is_none());
        db.update(&["strategy=strict".into()]).unwrap();
        assert!(db.answer(&id, "allow", &digest, 0, false).is_err());
        assert!(db.grants().unwrap().is_empty());
    }

    #[test]
    fn disable_is_sent_before_status_and_requires_explicit_confirmation() {
        use std::cell::Cell;
        let sent = Cell::new(false);
        disable_and_verify_with(
            90,
            |timeout| {
                assert_eq!(timeout, 90);
                sent.set(true);
                Ok(())
            },
            || {
                assert!(sent.get());
                Ok(kernel::Status::default())
            },
        )
        .unwrap();
        assert!(
            disable_and_verify_with(90, |_| Ok(()), || anyhow::bail!("status unavailable"))
                .is_err()
        );
        assert!(
            disable_and_verify_with(
                90,
                |_| Ok(()),
                || Ok(kernel::Status {
                    enabled: 1,
                    ..Default::default()
                })
            )
            .is_err()
        );
        let queried = Cell::new(false);
        assert!(
            disable_and_verify_with(
                90,
                |_| anyhow::bail!("disable failed"),
                || {
                    queried.set(true);
                    Ok(kernel::Status::default())
                }
            )
            .is_err()
        );
        assert!(!queried.get());
    }

    #[test]
    fn whitelisted_uid_bypasses_the_prompt_in_strict_mode() {
        let (_dir, db, report, request, mut settings) = fixture();
        settings["allowlist"] = json!([10123]);
        assert!(submit_fixture(&db, request, &report, &settings).unwrap());
        assert!(
            db.pending().unwrap().is_empty(),
            "no prompt for whitelisted uids"
        );
        let history = db.history().unwrap();
        assert_eq!(history[0]["decision"], "allow");
        assert_eq!(
            history[0]["outcome"],
            "whitelist_bypass_handoff_unconfirmed"
        );
    }
    #[test]
    fn whitelist_entry_matches_the_same_app_in_other_users() {
        let (_dir, db, report, request, mut settings) = fixture();
        // The request runs as uid 10123 while the entry is the same app in a
        // secondary user (1010123); whitelist matching is by appid.
        settings["allowlist"] = json!([1010123]);
        assert!(submit_fixture(&db, request, &report, &settings).unwrap());
        assert!(db.pending().unwrap().is_empty());
        let history = db.history().unwrap();
        assert_eq!(
            history[0]["outcome"],
            "whitelist_bypass_handoff_unconfirmed"
        );
    }
    #[test]
    fn manager_uid_is_protected_even_in_strict_mode_and_source_deny() {
        // Host fixtures cannot read the device packages.list; pin the manager
        // appid to 10999 for this process. Every other fixture uses 10123, so
        // parallel tests are unaffected.
        let previous = packages::override_manager_appid(10999);
        let (_dir, db, report, request, mut settings) = fixture_for_uid(10999);
        settings["strategy"] = json!("strict");
        db.source_policy(10999, "deny").unwrap();
        assert!(submit_fixture(&db, request, &report, &settings).unwrap());
        assert!(
            db.pending().unwrap().is_empty(),
            "the manager is never asked to confirm its own execution"
        );
        let history = db.history().unwrap();
        assert_eq!(history[0]["decision"], "allow");
        assert_eq!(
            history[0]["outcome"],
            "manager_protected_handoff_unconfirmed"
        );
        assert!(db.grants().unwrap().is_empty());
        packages::override_manager_appid(previous);
    }
    #[test]
    fn no_execution_before_an_explicit_allow() {
        let (dir, db, report, request, settings) = fixture();
        let output = dir.path().join("effect");
        let effect = output.clone();
        let worker_db = db.clone();
        let worker = std::thread::spawn(move || {
            if submit_fixture(&worker_db, request, &report, &settings).unwrap() {
                fs::write(effect, b"allowed").unwrap();
            }
        });
        let mut id = None;
        for _ in 0..100 {
            let pending = db.pending().unwrap();
            if let Some(v) = pending.first() {
                id = Some((
                    v["id"].as_str().unwrap().to_owned(),
                    v["digest"].as_str().unwrap().to_owned(),
                ));
                break;
            }
            std::thread::sleep(Duration::from_millis(10));
        }
        assert!(!output.exists(), "side effects must not precede consent");
        let (id, digest) = id.expect("gate published its pending request");
        db.answer(&id, "allow", &digest, 300, false).unwrap();
        worker.join().unwrap();
        assert_eq!(fs::read(output).unwrap(), b"allowed");
        assert!(db.grants().unwrap().is_empty());
    }
    #[test]
    fn explicit_deny_never_reaches_the_effect() {
        let (_dir, db, report, request, settings) = fixture();
        let worker_db = db.clone();
        let worker = std::thread::spawn(move || {
            submit_fixture(&worker_db, request, &report, &settings).unwrap()
        });
        let mut identity = None;
        for _ in 0..100 {
            if let Some(v) = db.pending().unwrap().first() {
                identity = Some((
                    v["id"].as_str().unwrap().to_owned(),
                    v["digest"].as_str().unwrap().to_owned(),
                ));
                break;
            }
            std::thread::sleep(Duration::from_millis(10));
        }
        let (id, digest) = identity.unwrap();
        db.answer(&id, "deny", &digest, 300, false).unwrap();
        assert!(!worker.join().unwrap());
        assert_eq!(db.history().unwrap()[0]["decision"], "deny");
    }
    #[test]
    fn expired_gate_is_deny_not_default_allow() {
        let (_dir, db, report, request, mut settings) = fixture();
        settings["timeout_secs"] = json!(0);
        assert!(!submit_fixture(&db, request, &report, &settings).unwrap());
        assert!(db.pending().unwrap().is_empty());
    }
    #[test]
    fn failed_history_never_hands_off_or_publishes_a_grant() {
        let (dir, db, report, request, settings) = fixture();
        let worker_db = db.clone();
        let worker = std::thread::spawn(move || {
            let decision = ask(&worker_db, request, &report, &settings)?;
            complete_decision(&worker_db, decision, &report, |_| {
                panic!("history failure must precede handoff")
            })
        });
        let (id, digest) = waiting_request(&db);
        // A directory at the destination makes the history rename fail even as root.
        fs::create_dir(dir.path().join("history").join(format!("{id}.json"))).unwrap();
        db.answer(&id, "temporary", &digest, 60, false).unwrap();
        assert!(worker.join().unwrap().is_err());
        assert!(db.grants().unwrap().is_empty());
        assert!(!db.has_grant(Some(10123), &digest).unwrap());
    }
    #[test]
    fn cancelled_handoff_does_not_remember_temporary_consent() {
        let (_dir, db, report, request, settings) = fixture();
        let digest = request["digest"].as_str().unwrap().to_owned();
        let decision = temporary_decision(&db, &report, request, &settings);
        assert!(db.grants().unwrap().is_empty());
        let result = complete_decision(&db, decision, &report, |allow| {
            assert!(allow);
            anyhow::bail!("kernel request cancelled or expired")
        });
        assert!(result.is_err());
        assert!(db.grants().unwrap().is_empty());
        assert!(!db.has_grant(Some(10123), &digest).unwrap());
    }
    #[test]
    fn expired_final_handoff_never_publishes_temporary_permission() {
        let (_dir, db, report, request, settings) = fixture();
        let mut decision = temporary_decision(&db, &report, request, &settings);
        decision.allowed_request.as_mut().unwrap()["expires_at"] = json!(store::now() - 1);
        let result = complete_decision(&db, decision, &report, |_| {
            panic!("expired final handoff must not be called")
        });
        assert!(result.is_err());
        assert!(db.grants().unwrap().is_empty());
    }
    #[test]
    fn grant_io_failure_does_not_retroactively_deny_a_successful_handoff() {
        let (dir, db, report, request, settings) = fixture();
        let decision = temporary_decision(&db, &report, request, &settings);
        let grants = dir.path().join("grants");
        fs::remove_dir(&grants).unwrap();
        fs::write(&grants, b"injected storage failure").unwrap();
        assert!(
            complete_decision(&db, decision, &report, |allow| {
                assert!(allow);
                Ok(())
            })
            .unwrap()
        );
        fs::remove_file(&grants).unwrap();
        let reopened = Store::open(dir.path()).unwrap();
        assert!(reopened.grants().unwrap().is_empty());
    }
    #[test]
    fn safe_report_is_auto_approved_without_prompt() {
        let (dir, db, report, request, mut settings) = fixture();
        settings["auto_allow_safe"] = json!(true);
        let output = dir.path().join("effect");
        let effect = output.clone();
        let worker_db = db.clone();
        let worker = std::thread::spawn(move || {
            if submit_fixture(&worker_db, request, &report, &settings).unwrap() {
                fs::write(effect, b"allowed").unwrap();
            }
        });
        worker.join().unwrap();
        assert!(db.pending().unwrap().is_empty());
        assert_eq!(db.history().unwrap()[0]["decision"], "allow");
        assert_eq!(fs::read(output).unwrap(), b"allowed");
        assert!(db.grants().unwrap().is_empty());
    }
    #[test]
    fn missing_auto_allow_key_defaults_to_auto_approve() {
        let (_dir, db, report, request, mut settings) = fixture();
        settings.as_object_mut().unwrap().remove("auto_allow_safe");
        assert!(submit_fixture(&db, request, &report, &settings).unwrap());
        assert!(db.pending().unwrap().is_empty());
        assert_eq!(db.history().unwrap()[0]["decision"], "allow");
        assert!(db.grants().unwrap().is_empty());
    }
    #[test]
    fn medium_risk_still_requires_explicit_consent() {
        let (_dir, db, report, mut request, mut settings) = fixture();
        settings["strategy"] = json!("strict");
        request["report"]["risk"] = json!("medium");
        let worker_db = db.clone();
        let worker =
            std::thread::spawn(move || submit_fixture(&worker_db, request, &report, &settings));
        let (id, digest) = waiting_request(&db);
        db.answer(&id, "allow", &digest, 300, false).unwrap();
        assert!(worker.join().unwrap().unwrap());
    }
    #[test]
    fn temporary_consent_is_published_only_after_successful_handoff() {
        let (_dir, db, report, request, settings) = fixture();
        let digest = request["digest"].as_str().unwrap().to_owned();
        let decision = temporary_decision(&db, &report, request, &settings);
        assert!(
            complete_decision(&db, decision, &report, |allow| {
                assert!(allow);
                assert!(db.grants().unwrap().is_empty(), "grant preceded kernel ACK");
                Ok(())
            })
            .unwrap()
        );
        assert_eq!(db.grants().unwrap().len(), 1);
        assert!(db.has_grant(Some(10123), &digest).unwrap());
    }
    #[test]
    fn observe_strategy_logs_without_prompting() {
        let (_dir, db, report, mut request, mut settings) = fixture();
        settings["strategy"] = json!("observe");
        request["report"]["risk"] = json!("high");
        request["report"]["complete"] = json!(false);
        assert!(submit_fixture(&db, request, &report, &settings).unwrap());
        assert!(db.pending().unwrap().is_empty());
        let history = db.history().unwrap();
        assert_eq!(history[0]["decision"], "allow");
        assert_eq!(history[0]["outcome"], "observe_logged_handoff_unconfirmed");
        assert!(db.grants().unwrap().is_empty());
    }
    #[test]
    fn observe_strategy_still_honors_source_deny() {
        let (_dir, db, report, request, mut settings) = fixture();
        settings["strategy"] = json!("observe");
        db.source_policy(10123, "deny").unwrap();
        assert!(!submit_fixture(&db, request, &report, &settings).unwrap());
        let history = db.history().unwrap();
        assert_eq!(history[0]["decision"], "deny");
        assert_eq!(history[0]["outcome"], "source_policy_denied");
    }
    #[test]
    fn strict_strategy_never_auto_approves_even_safe_reports() {
        let (_dir, db, report, mut request, mut settings) = fixture();
        settings["strategy"] = json!("strict");
        request["report"]["risk"] = json!("safe");
        request["report"]["complete"] = json!(true);
        let worker_db = db.clone();
        let worker =
            std::thread::spawn(move || submit_fixture(&worker_db, request, &report, &settings));
        let (id, digest) = waiting_request(&db);
        assert_eq!(
            db.history().unwrap().len(),
            0,
            "strict must wait for the owner"
        );
        db.answer(&id, "allow", &digest, 300, false).unwrap();
        assert!(worker.join().unwrap().unwrap());
        assert_eq!(
            db.history().unwrap()[0]["outcome"],
            "consent_recorded_handoff_unconfirmed"
        );
    }
    #[test]
    fn strict_strategy_ignores_temporary_grants() {
        let (_dir, db, report, request, mut settings) = fixture();
        settings["strategy"] = json!("strict");
        let digest = request["digest"].as_str().unwrap().to_owned();
        db.grant(&request, 60).unwrap();
        assert!(db.has_grant(Some(10123), &digest).unwrap());
        let worker_db = db.clone();
        let worker = std::thread::spawn(move || {
            submit_fixture(&worker_db, request, &report, &settings).unwrap()
        });
        let (id, answer_digest) = waiting_request(&db);
        assert_eq!(answer_digest, digest);
        db.answer(&id, "deny", &answer_digest, 300, false).unwrap();
        assert!(!worker.join().unwrap());
        assert_eq!(db.history().unwrap()[0]["outcome"], "user_denied");
    }
    #[test]
    fn smart_strategy_logs_without_prompting_even_with_a_grant() {
        let (_dir, db, report, request, mut settings) = fixture();
        settings["strategy"] = json!("smart");
        db.grant(&request, 60).unwrap();
        assert!(submit_fixture(&db, request, &report, &settings).unwrap());
        assert!(db.pending().unwrap().is_empty());
        let history = db.history().unwrap();
        assert_eq!(history[0]["decision"], "allow");
        assert_eq!(history[0]["outcome"], "smart_logged_handoff_unconfirmed");
    }
    #[test]
    fn off_strategy_passes_through_without_recording() {
        let (_dir, db, report, request, mut settings) = fixture();
        settings["strategy"] = json!("off");
        assert!(submit_fixture(&db, request, &report, &settings).unwrap());
        assert!(db.history().unwrap().is_empty());
        assert!(db.pending().unwrap().is_empty());
    }
}
