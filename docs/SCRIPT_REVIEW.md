# Script execution review

## Status and scope

This feature reviews recognized native `execve`/`execveat` script entries before the original syscall runs. It is an execution-consent gate, not a shell sandbox and not an isolation boundary against a program already holding unrestricted root. Enabling it does not make every possible interpreter, in-process VM, shell builtin, or future stdin command observable. The manager displays the actual kernel capability and these limits.

## Why the previous partition prompt was wrong

- `block_guard::inspect` used to assign `Fatal`/unknown partition to every unrecognized interpreter invocation, even when there was no write. That fallback is removed. Unknown script content now belongs to script review.
- The old manager target fallback was `?`; the new fallback is an explicit unknown target, with no fabricated partition name.
- Unknown byte ranges no longer imply the entire partition. Existing direct partition writes continue through their dedicated guard.
- `su` used to join argv and sometimes inspect its second argument instead of the executable. The integration now carries the actual program and argument vector.

## Architecture

1. `kernel/feature/script_guard.c` classifies supported script starts and captures a bounded argument vector in the syscall body. It does not wait in a kprobe or a tracepoint. It tracks originating app/shell UIDs across supported grants and process creation, rather than trusting a process name.
2. An independent ABI in `uapi/script_guard.h` supplies CONFIG, POLL, ANSWER and STATUS. Pending queue capacity is 32, the deadline is 5–120 seconds (default 90), IDs are monotonic and decisions are request-specific. Stop/timeout/cancellation denies the pending invocation.
3. `userspace/csud/src/script_review/kernel.rs` validates ABI framing and cross-checks the captured process start against proc, including the broker time namespace. It denies undecodable input.
4. `process.rs` records UID, PID, parent and bounded ancestry; package names shown by the manager come from PackageManager by UID, not caller-supplied strings.
5. `collector.rs` reads regular files within the requesting process root/mount view, with byte/file/depth limits and inode/hash revalidation. No script is executed during analysis.
6. `analysis.rs` parses shell words, quoting, assignments, redirects and supported control/call forms. It reasons about command arguments and targets, not words inside comments or quoted output. Dynamic or unsupported behavior is incomplete.
7. `store.rs` publishes private nonce requests and atomic one-shot answers, with UID/content/argument digest-scoped, expiring grants and redacted history.
8. `mod.rs` applies the configured strategy to each request: `off` (no record and no prompt), `observe` (records the request and lets it run without prompting, while explicit `deny` source policies still block), `smart` (records every covered request and lets it run; partition behavior is decided by the runtime behavior guard), or `strict` (every covered request waits for explicit approval; temporary grants are not reused). `smart` and `observe` never block a script. `strict` rechecks captured source files before a gated allow, then sends a request-specific allow. Before any strategy decision, the manager's own appid is protected: a manager-origin request is recorded as `manager_protected_handoff_unconfirmed` and allowed without a prompt, ahead of explicit `deny` source policies, and the kernel never queues manager-origin executions at all. Next, the root-authorization whitelist exempts system-installed apps (`allow_system`, default on) and appids in `allowlist`: an exempt request is recorded as `whitelist_bypass_handoff_unconfirmed` and never prompts, but an explicit `deny` source policy still applies. A cold manager is opened with an ID only. Full request contents are never placed in the launch intent.
9. The manager presents a dynamic report and explicit allow/deny controls. AI has no execution or authorization callback.

## Runtime behavior guard

The partition guard is separate from script review. It is active for a command
started through `su` when all of these hold: the caller is root, the block-guard
mode is not `off`, and the kernel supports `SECCOMP_RET_USER_NOTIF` (probed with
`SECCOMP_GET_ACTION_AVAIL`). Before `exec`, the child installs a seccomp filter
that sends these calls to the parent `su` process instead of executing them:

- `openat`/`openat2` (and legacy `open`/`creat` on x86_64) when the resolved target
  is a block device. The operation is `read` for `O_RDONLY` without `O_TRUNC`, and
  `write` otherwise; `O_PATH` is skipped.
- `ioctl` for `BLKDISCARD`, `BLKSECDISCARD`, `BLKZEROOUT`, `BLKFLSBUF`, `BLKRRPART`
  and `BLKPG` when the descriptor is a block device.
- `init_module`, `finit_module`, `delete_module`, `reboot`, `kexec_load` and
  `kexec_file_load`.

The parent resolves the path through `/proc/<pid>/root` (and the caller's cwd or
dirfd for relative paths), applies the existing tier and impact model, and calls
the same consent card. Allow continues the syscall; deny returns `EPERM`; terminate
kills the process tree and exits. The filter and supervisor are inherited by every
child in the script, so `sh /path/x.sh` and a loop over
`/dev/block/by-name/*` are judged by what they actually open, not by their text.

Commands started by the manager itself are outside this guard: the supervisor is not
installed for a `su` whose ancestor chain contains the manager appid, and a guarded
access whose ancestry contains the manager appid is allowed without a card, because
manager processes are protected. Actions the manager runs through its own root shell
(`am`, `svc`, `appops`, its helper commands) are therefore never held here; commands
started separately through the `su` executable by other apps are still supervised.

If notification is unavailable, or the architecture is not `aarch64`/`x86_64`,
the fallback classifies the command line only and can miss paths built at runtime,
variables, loops and script contents. The guard covers only processes started
through `su`; a program that already holds root without that path is outside it
(the kernel LSM guard still refuses block-device writes, but not reads). A second
thread can rewrite an `openat` path between the supervisor's read and the kernel's
use; the notification and path resolution narrow, but do not close, that TOCTOU
window. `io_uring` open operations and descriptors already open before the filter
was installed are not covered. These limits are shown as coverage notes in the
manager.

## Supported source and lifetime rules

- App IDs (including secondary Android users) and ADB/terminal shell UID sources are candidates; a successful root transition preserves the pre-grant source. Supported native child creation inherits that record.
- A real PID/task lifetime, not a cached numeric PID alone, identifies a source. Allocation/tracking failures must fail closed before granting a new external privileged execution path.
- PID 1, kernel threads and OS service UIDs are not held behind an approval UI. The broker activates after boot completion; it does not alter init_boot, OTA or recovery startup.
- Only root-involving executions are held: `csu_script_guard_exec` returns before queueing unless the executing task's effective uid is 0. Ordinary app scripts, `dex`/interpreter launches and other non-root execs are never gated, so a strict strategy cannot break normal application activity.
- Manager process protection: executions whose source appid is the manager appid (`is_uid_manager` in the kernel) are never queued by the gate. In the broker, a manager-origin request is recorded as `manager_protected_handoff_unconfirmed` and allowed before source-deny policies, so the manager's shell commands, `am`, `svc`, `appops` and its own tools are never held. The consent guard lets manager ancestors through without a card, and the behavior guard does not install a seccomp supervisor for `su` started by the manager. The manager is identified by uid (the `me.weishu.claudsu` entry in `/data/system/packages.list` for the broker, the kernel manager appid for the kernel gate) — never by process name or command line.
- Root-authorization whitelist: system-installed packages — detected from the trailing `@system` or `@product` marker of a `/data/system/packages.list` line (older entries with a `/system`, `/product`, `/vendor`, `/odm` or `/system_ext` install path still count) — while `allow_system` is true, and appids in `allowlist` bypass the interactive prompt. Entries are appids, so one entry covers the app in every Android user profile; the per-app switch lives in root authorization → app authorization. `allow_system` defaults to exempt. Exempt executions are still recorded as `whitelist_bypass_handoff_unconfirmed`; explicit `deny` source policies run first. If `packages.list` cannot be read, no package is exempt and the strategy decides.
- Identity comes from the kernel-captured source UID through the package list; no environment variable, process name, shell path or display label grants a trusted-system exemption.

## Review and authorization

The report separates observed targets/effects from uncertainty. Risk labels are `safe`, `low`, `medium`, `high`, `critical`, `unknown`; safe means no obvious risky operation was found in the captured, supported static input, not a proof of runtime safety. Known severe findings are retained even if another part of the analysis is incomplete.

Every request contains source evidence, program/argv, working directory, creation/expiry, content digest, source identities, findings, targets, affected scopes, reasons and limitations. Unknown information stays unknown.

- `allow`: applies to that request only; it never creates a whitelist entry. Permanent exemptions exist only through the explicit root-authorization whitelist (`allowlist`/`allow_system`).
- Strategies: `off` returns without publishing a request, prompting or writing history. `observe` records the request as `observe_logged_handoff_unconfirmed` and lets it run without a prompt. `smart` records the request as `smart_logged_handoff_unconfirmed` and lets it run without a prompt. In both, explicit source-deny policies still apply. `strict` asks for every covered non-exempt execution and ignores temporary grants; the manager is protected (`manager_protected_handoff_unconfirmed`), and system-installed apps and whitelisted appids bypass the prompt (`whitelist_bypass_handoff_unconfirmed`). Explicit `deny` source policies apply to every strategy that records a request. The runtime behavior guard, not the script strategy, decides whether a partition read or write waits for the owner.
- `deny`: blocks that invocation. Closing the UI or missing its deadline is not approval.
- `temporary`: explicit opt-in for complete non-high-risk reports only; binds UID, program/arguments/working directory and source digests, for at most one hour. It is revocable.
- Source policies are `ask` or `deny`, never an implicit permanent allow. There is no hidden permanent whitelist; manager protection is a built-in rule keyed by the manager appid, and the root-authorization whitelist above is the only explicit user-editable exemption list, visible in the app authorization screen.
- The direct-confirm setting only removes the typing step; clicking remains required. Severe/unknown/incomplete reports still require an extra acknowledgement.

A temporary grant is not published while consent is merely being collected. Required history writes and final source/process/expiry checks run first; the kernel must then accept that request-specific handoff. A cancelled/expired handoff or failed history write leaves no new grant. On older kernels, the boundary is permission to return to the final pre-exec call, not observed execution success. Grant publication uses an atomic no-replace rename. A failure before publication means this execution remains a one-off; a directory-sync failure after rename is explicitly reported as already published with unconfirmed durability, never as an absent grant. Neither a later grant-write error nor a later audit warning can retroactively deny an accepted handoff.

## Static input bounds

- At most 256 captured argv items / 8192 argv bytes in the kernel.
- At most 32 source files, 64 KiB each / 256 KiB total and four levels of script references.
- The analyzer limits tokens, commands and findings. Every exhausted bound marks the analysis incomplete.
- Ordinary symlinks are resolved within a pinned process root when `openat2` is supported. Magic links, virtual/special files and unsafe fallback paths are rejected, not silently read from the broker namespace.
- Already captured file identities and hashes are checked again immediately before release. This narrows but does not eliminate the later file/dependency TOCTOU window.

## Remote AI and privacy

No network request occurs while opening a prompt, parsing a report, polling pending items or displaying history. The user must configure a provider, open the explicit AI panel, preview the exact payload and confirm sending it. Without configuration, the UI shows configuration status and an entry to configure it, not a fake analysis button.

Settings default to protocol, model and API key. OpenAI-compatible chat, Anthropic Messages and Gemini generateContent have native request/authentication/response handling; provider label and full endpoint are advanced overrides. Existing encrypted configurations without a protocol remain OpenAI-compatible. A saved key is reused only when protocol, endpoint and model are unchanged, and keys are never placed in a URL.

The default payload is an allowlisted projection of risk/category/completeness and counts, without source text, full paths, command arguments, device identity or process details. Full content requires a separate opt-in and comes only from that live request. Source path/digest consistency is checked before sending. The provider client is separate from the app-wide networking client, uses HTTPS, has time/response bounds, and does not follow redirects or add device headers. API keys are encrypted with AndroidKeyStore in no-backup storage. Provider errors and logs do not echo secrets.

AI output is untrusted advisory text. It does not change local risk findings, authorize execution, obtain root, execute tools, or create a grant.

## Audit data

Pending content is root-private and removed after decision/expiry. Persistent history is bounded to 128 items and excludes raw script text, argv, file paths, process executable chains and free-text findings. It retains request digest, source UID, risk/category summary, decision and an honest outcome state. An exec handoff is not reported as a successful command exit. Full process exit status is not available from this pre-exec queue.

## Compatibility mode and independent guards

Settings → LumiSU compatibility mode is an explicit action. Opening it only reads policy state; it does not arm or disable a guard. The manager identifies its own environment as LumiSU by default. Compatibility opts into runtime root-implementation probing without changing root authorization or ABI checks.

Script review `off` disables that execution gate only. Partition behavior consent, module/power rules, zero-write budgets and the traditional `su_compat` feature are independent. An already supervised process can retain its seccomp filter after settings change; close and reopen root apps before retesting.

The compatibility action saves the current configuration, disables script and partition interception and the zero-write budget, selects observation for module/power rules, enables traditional `su`, then verifies the kernel and saved state. Explicit deny rules are preserved; if they remain, full compatibility is not reported. Restoration reapplies the saved configuration rather than recreating a stale kernel/file mismatch. Every restoration step is attempted even when another fails, and failed recovery retains the snapshot. The saved absence of a per-feature `su` override is preserved.

`security peek` uses the additive read-only security-status ioctl. Unlike the legacy `security rules`/`status` commands, it neither pushes rules nor drains audit events. `script-review config` reports `kernel_enabled` independently of broker presence; unknown kernel state is not a disabled gate. A matching rebuilt kernel module is required for compatibility verification. Partition settings likewise show unknown/error when a command or readback fails.

For `su` fallback with validated `off` or missing default configuration, the daemon skips opening history/request directories. Unreadable, malformed, linked or insecure configuration still returns an error, and an armed kernel gate retains authority.

## CLI

```sh
csud script-review config
csud script-review config strategy=observe
csud script-review config direct_confirm=1
csud script-review config allowlist=+10123
csud script-review config allowlist=-10123
csud script-review config allow_system=0
csud script-review pending
csud script-review show REQUEST_ID
csud script-review content REQUEST_ID
csud script-review answer REQUEST_ID deny DIGEST
csud script-review answer REQUEST_ID allow DIGEST --acknowledged
csud script-review history
csud script-review grants
csud script-review revoke GRANT_ID
csud script-review source-policy UID ask
csud script-review check 'getprop ro.product.model'
```

`check` only analyzes its argument. It never evaluates it. Control commands require root; source labels are never accepted as authority.

## Known boundaries

- Existing shell builtins, `source`/`eval`, future stdin and interactive sessions do not necessarily create exec syscalls. A bare interactive shell is not itself treated as a submitted script.
- Compatibility (32-bit) syscalls are not covered by the native dispatcher. Renamed/custom interpreters and in-process execution can escape classifier coverage.
- A path that cannot be reached (open fails with `ENOENT`, `ENOTDIR`, `ENAMETOOLONG` or `ELOOP`) is not submitted as an unknown script: the guard defers to the remaining exec hooks and the original syscall. This preserves the virtual `sucompat` path `/system/bin/su`, which is intentionally absent from the filesystem. Other open failures (permission, descriptor and memory errors) remain fail-closed as unknown content.
- Static analysis assumes standard command semantics unless explicit environment/alias or unknown executable information makes it incomplete. It does not simulate all external programs, network replies, devices or conditional runtime states.
- A process already orphaned before origin tracking was enabled may have no recoverable source evidence. Such coverage must not be claimed retroactively.
- Revalidating argv, source files and identity is not an immutable execution snapshot. Runtime changes, inherited environment and dependency races remain limits.
- The gate is disabled by default: settings schema 2 stores a `strategy` of `off`, `observe`, `smart` or `strict` (default `off`), plus `allowlist` (appids, at most 512) and `allow_system` (default `true`). `enabled` remains on the wire for older manager builds and always equals `strategy != off`. Configs without `strategy` derive it from legacy fields: `enabled=false` becomes `off`, `enabled=true` with `auto_allow_safe=false` becomes `strict`, and other `enabled=true` configs become `smart`. Legacy configs without schema 2 are migrated in memory to `off` and require a fresh explicit choice; opening the security center or diagnostics never starts or arms the broker.
- Enabling a supported gate explicitly spawns a detached broker (double-fork into the init process group and cgroup, not bound to the Manager root shell or init boot child), waits for actual kernel registration and reports a bounded startup error; a requested toggle is not presented as an active gate.
- The dedicated broker keeps its main polling thread alive. Main-thread exit, a non-leader exec that replaces its leader, or broker termination marks it offline, cancels pending requests and clears the kernel enabled state, so a dead broker cannot leave a permanent fail-closed shell/exec gate. Surviving secondary threads alone do not preserve registration.
- Degraded mode: while the gate is enabled, an exec that reaches the queue when the broker is not live, or when the 32-slot pending queue is full, is deferred to the original syscall unjudged instead of blocking. The kernel status keeps reporting `broker_online=0` and the manager's limitation list names this case; enforcement coverage is reduced, not guaranteed.
- Origin tracking/capacity exhaustion degrades provenance coverage but never fails a native clone/fork/vfork; only an actual supported script exec through a live enabled gate blocks.
- Root can intentionally disable the feature, edit policy, or replace the monitor. This mechanism does not contain unrestricted root code.
- Manager process protection has two layers: the kernel skips executions whose source appid equals the kernel manager appid, and the broker separately recognizes the manager package from `/data/system/packages.list`. If the package list cannot be read, the broker cannot recognize manager-origin requests (the whitelist and strategy decide), while the kernel exemption still applies as long as the kernel knows the manager appid.
- The manager cards (script review and block-guard consent) are started from the daemon as root with `cmd activity start-activity ... -f 0x10200000` (`NEW_TASK | RESET_TASK_IF_NEEDED`), falling back to `am start ... --activity-single-top --activity-exclude-from-recents -f 0x10200000`; `cmd`/`am` output and exit status are captured, and a refused start logs its reason under logcat tag `LumiSU`. The earlier `--activity-new-task` option was rejected by `Intent.parseCommandArgs` with `Unknown option`, so the card never opened and every request that needed a person timed out. An app force-stopped by its owner can still refuse a root start; the request then times out as a refusal.
- Candidate source/test success alone does not prove target-device boot, kernel hook coverage, UI launch permission or end-to-end interception. Those require matching-device validation.

## Validation commands

```sh
python3 scripts/test_script_analysis.py
python3 scripts/test_script_review.py
python3 scripts/test_security_status.py
cd manager
./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin --offline
./gradlew :app:testDebugUnitTest --offline --rerun
```

The `1.0.42-test` local candidate passed 54 Rust authorization fixtures, 12 analyzer groups and two read-only kernel-status regressions. Its manager suite passed 658 tests across 97 suites, including compatibility switching, independent restoration failures, unknown-state feedback and layout/interaction coverage. Android-target check and formatting passed. Full-tree Android Clippy retains 177 pre-existing deny-level diagnostics; added lines have no diagnostics and the full lint run is not claimed to pass. Signed-artifact checks and target-device acceptance are reported separately.

The final validation report must distinguish host tests, Android-target compile, kernel builds, signed APK verification and actual device acceptance. No target device acceptance is recorded yet.
