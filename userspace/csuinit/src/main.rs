#![no_main]
mod init;
use rustix::{cstr, runtime::execve};

/// # Safety
/// Android early-boot entry point; argv and envp are supplied by the kernel.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn main(_argc: i32, argv: *const *const u8, envp: *const *const u8) -> i32 {
    if let Err(error) = init::init() {
        log::error!(
            "LumiSU early init failed: {error:#}; continuing to real Android init without root"
        );
    }
    // /init is used ONLY after atomically repointing it to a validated Android
    // init. This preserves comm=init, required by kernel rc-injection hooks,
    // while failure paths must never re-exec an unchanged root wrapper.
    for (name, path) in [
        ("/init.real", cstr!("/init.real")),
        ("/system/bin/init", cstr!("/system/bin/init")),
    ] {
        if let Err(error) = csuinit::safe_android_init(name) {
            log::error!("Reject unsafe init candidate {name}: {error:#}");
            continue;
        }
        match init::point_to_android_init(name) {
            Ok(()) => unsafe {
                execve(cstr!("/init"), argv, envp);
            },
            Err(error) => {
                // Fail-open to Android without another root-wrapper recursion.
                // This is only a recovery path; normal boot uses /init above.
                log::error!(
                    "Cannot atomically update /init link: {error:#}; trying validated Android fallback"
                );
                unsafe {
                    execve(path, argv, envp);
                }
            }
        }
        log::error!("exec of real Android init failed: {name}");
    }
    // PID 1 must not return/exit (which panics the kernel). All normal layouts
    // were validated by the offline installer; a broken image requires restore.
    log::error!("No safe Android init available. Restore the original boot/init_boot image.");
    loop {
        std::thread::sleep(std::time::Duration::from_secs(60));
    }
}
