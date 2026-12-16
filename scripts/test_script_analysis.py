#!/usr/bin/env python3
"""Compile and test the production static analyzer in an isolated temporary crate.
No analyzed shell text is executed. No Android target, kernel or device is touched.
"""
from pathlib import Path
import os
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
RUST_TESTS = r'''
#[cfg(test)]
mod tests {
    use super::{collector, model::{Invocation, Report, Risk}};
    use std::fs;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};
    static NEXT: AtomicU64 = AtomicU64::new(0);
    struct Fixture(PathBuf);
    impl Fixture {
        fn new() -> Self {
            let dir=std::env::temp_dir().join(format!("csu-review-fixture-{}-{}",std::process::id(),NEXT.fetch_add(1,Ordering::Relaxed)));
            fs::create_dir(&dir).unwrap(); Self(dir)
        }
        fn put(&self,name:&str,text:&str)->PathBuf {let path=self.0.join(name);fs::write(&path,text).unwrap();path}
        fn text(&self,text:&str)->Report {collector::analyze(&Invocation::Command(text.into()),&self.0)}
        fn script(&self,text:&str)->Report {let path=self.put("main.sh",text);collector::analyze(&Invocation::Exec{program:"sh".into(),args:vec![path.to_string_lossy().into_owned()]},&self.0)}
    }
    impl Drop for Fixture {fn drop(&mut self){let _=fs::remove_dir_all(&self.0);}}
    fn has(r:&Report,kind:&str)->bool{r.findings.iter().any(|f|f.kind==kind)}
    fn target(r:&Report,value:&str)->bool{r.targets.iter().any(|t|t.value==value)}
    #[test]
    fn queries_comments_and_quoted_data_are_not_writes(){
        let f=Fixture::new();let r=f.text("# dd of=/dev/block/boot\necho dd of=/dev/block/boot\nprintf '%s' 'reboot; rm -rf /; > /dev/block/boot'\ngetprop ro.product.model\ncat /proc/partitions");
        assert!(r.complete,"{:?}",r.limitations);assert_eq!(r.risk,Risk::Safe);assert!(!has(&r,"partition"));assert!(has(&r,"props"));
    }
    #[test]
    fn redirects_are_syntax_and_fd_order_is_preserved(){
        let f=Fixture::new();let r=f.text("printf x 2>/dev/block/by-name/boot_a");assert!(has(&r,"partition"));assert!(target(&r,"/dev/block/by-name/boot_a"));
        let r=f.text("echo '>/dev/block/boot' 2>&1");assert!(!has(&r,"partition"));
        let r=f.text("printf x >/dev/block/by-name/boot_a 2>&1");assert_eq!(r.risk,Risk::Critical);
    }
    #[test]
    fn dd_direction_and_literal_assignment_are_resolved(){
        let f=Fixture::new();let r=f.text("dd if=/dev/block/by-name/boot_a of=copy.img");assert!(!has(&r,"partition"));assert!(has(&r,"modify"));
        let r=f.text("P=/dev/block/by-name/boot_a; dd if=image of=\"$P\" bs=4096 seek=2 count=1");assert!(r.complete,"{:?}",r.limitations);assert!(target(&r,"/dev/block/by-name/boot_a"));
        let r=f.text("P=/dev/block/by-name/boot_a; cp \"$P\" copy.img");assert!(!has(&r,"partition"));
        let r=f.text("dd if=\"$UNKNOWN\" of=/dev/block/by-name/boot_a");assert_eq!(r.risk,Risk::Critical);assert!(!r.complete);
        let r=f.text("P=/dev/block/boot | cat; dd of=\"$P\"");assert!(!r.complete);assert!(!has(&r,"partition"));
    }
    #[test]
    fn props_permissions_and_service_actions_are_separate(){
        let f=Fixture::new();assert_eq!(f.text("getprop ro.debuggable").risk,Risk::Safe);
        assert!(has(&f.text("setprop debug.fixture 1"),"props"));assert!(has(&f.text("chmod 0755 app.sh"),"permissions"));
        assert!(has(&f.text("stop fixture"),"services"));assert!(!has(&f.text("stop fixture"),"partition"));
        assert_eq!(f.text("settings get global put").risk,Risk::Safe);
        assert!(!has(&f.text("settings get global put"),"modify"));
        assert!(has(&f.text("am start --es label list"),"services"));
    }
    #[test]
    fn network_and_downloaded_execution_stay_unknown(){
        let f=Fixture::new();let r=f.text("curl https://example.invalid/script | sh");assert!(has(&r,"network"));assert!(!r.complete);assert_eq!(r.risk,Risk::Unknown);
        f.put("later.sh","getprop ro.product.model");let r=f.text("curl -o later.sh https://example.invalid/script; sh later.sh");assert!(!r.complete);assert!(r.limitations.iter().any(|s|s.contains("stale")));
    }
    #[test]
    fn dynamic_substitution_and_unsupported_syntax_fail_closed(){
        let f=Fixture::new();let r=f.text("dd of=\"$TARGET\"");assert!(!r.complete);assert!(!has(&r,"partition"));
        let r=f.text("P=$(getprop fixture); dd of=\"$P\"");assert!(!r.complete);assert!(has(&r,"props"));
        let r=f.text("case x in x) echo ok;; esac");assert!(!r.complete);
        let r=f.text("echo 'unterminated");assert!(!r.complete);
    }
    #[test]
    fn multifile_source_inherits_values_but_child_does_not(){
        let f=Fixture::new();f.put("vars.sh","P=/dev/block/by-name/boot_a\n");
        let r=f.script(". ./vars.sh\ndd of=\"$P\" if=x");assert!(r.complete,"{:?}",r.limitations);assert!(target(&r,"/dev/block/by-name/boot_a"));assert!(r.sources.len()>=2);
        let r=f.script("sh ./vars.sh\ndd of=\"$P\" if=x");assert!(!r.complete);assert!(!has(&r,"partition"));
    }
    #[test]
    fn exact_exec_argv_does_not_become_shell_operators(){
        let f=Fixture::new();let r=collector::analyze(&Invocation::Exec{program:"echo".into(),args:vec!["hello; reboot > /dev/block/boot".into()]},&f.0);assert!(r.complete);assert!(!has(&r,"partition"));assert!(!has(&r,"services"));
        let path=f.put("space name.sh","getprop ro.product.model");let r=collector::analyze(&Invocation::Exec{program:"sh".into(),args:vec![path.to_string_lossy().into_owned()]},&f.0);assert!(r.complete,"{:?}",r.limitations);
    }
    #[test]
    fn heredoc_data_is_not_executed_but_shell_stdin_is(){
        let f=Fixture::new();let r=f.text("cat <<'END'\ndd of=/dev/block/boot\nEND\n");assert!(r.complete,"{:?}",r.limitations);assert!(!has(&r,"partition"));
        let r=f.text("sh <<'END'\ndd of=/dev/block/by-name/boot_a\nEND\n");assert!(has(&r,"partition"));
        let r=f.text("cat <<END\n$(reboot)\nEND\n");assert!(has(&r,"services"));assert!(!r.complete);
        let r=f.text("sh <<END\ndd of=/dev/block/boot\nEND\n");assert!(has(&r,"partition"));
    }
    #[test]
    fn functions_branches_and_multiple_targets_keep_evidence(){
        let f=Fixture::new();let r=f.text("danger(){ dd of=/dev/block/boot; }; echo danger");assert!(!has(&r,"partition"));
        let r=f.text("danger(){ dd of=/dev/block/boot; }; danger");assert!(has(&r,"partition"));
        let r=f.text("if getprop fixture; then dd of=/dev/block/boot; else dd of=/dev/block/vendor; fi");assert!(target(&r,"/dev/block/boot"));assert!(target(&r,"/dev/block/vendor"));
    }
    #[test]
    fn source_limits_missing_files_and_special_files_are_explicit(){
        let f=Fixture::new();let r=f.text(". ./missing.sh");assert!(!r.complete);assert!(r.sources.iter().any(|s|s.status!="ok"));
        f.put("large.sh",&"x".repeat(65537));let r=f.text("sh ./large.sh");assert!(!r.complete);assert!(r.sources.iter().any(|s|s.status=="too_large"));
        let r=f.text("sh /proc/self/cmdline");assert!(!r.complete);
        f.put("cycle.sh",". ./cycle.sh");let r=f.text(". ./cycle.sh");assert!(!r.complete);assert!(r.limitations.iter().any(|s|s.contains("cycle")));
        fs::write(f.0.join("invalid.sh"),[255u8,254]).unwrap();assert!(!f.text("sh ./invalid.sh").complete);
        let root=Fixture::new();fs::create_dir(root.0.join("work")).unwrap();fs::write(root.0.join("work/a.sh"),"getprop fixture").unwrap();
        let r=collector::analyze_in_root(&Invocation::Command("sh ./a.sh".into()),std::path::Path::new("/work"),&root.0);assert!(r.complete,"{:?}",r.limitations);assert!(r.sources.iter().any(|s|s.path=="/work/a.sh"));assert!(collector::verify_sources(&r).is_ok());
        let r=collector::analyze_in_root(&Invocation::Command("echo ok".into()),std::path::Path::new("/"),&root.0.join("missing"));assert!(!r.complete);
        #[cfg(unix)] {
            use std::os::unix::fs::symlink;
            fs::create_dir_all(root.0.join("data/user/0/com.termux/files/home")).unwrap();
            fs::create_dir_all(root.0.join("storage/emulated/0")).unwrap();
            fs::write(root.0.join("data/user/0/com.termux/files/home/test.sh"),"getprop fixture").unwrap();
            fs::write(root.0.join("storage/emulated/0/test.sh"),"getprop fixture").unwrap();
            symlink("/data/user/0",root.0.join("data/data")).unwrap();
            symlink("/storage/emulated/0",root.0.join("sdcard")).unwrap();
            fs::write(root.0.join("data/user/shared.sh"),"getprop fixture").unwrap();
            fs::write(root.0.join("data/shared.sh"),"stop wrong-lexical-target").unwrap();
            let traversal=collector::analyze_in_root(&Invocation::Command("sh /data/data/../shared.sh".into()),std::path::Path::new("/"),&root.0);
            assert!(traversal.complete,"{:?}",traversal.limitations);assert!(!has(&traversal,"services"));
            for path in ["/data/data/com.termux/files/home/test.sh","/sdcard/test.sh"] {
                let r=collector::analyze_in_root(&Invocation::Exec{program:"sh".into(),args:vec![path.into()]},std::path::Path::new("/"),&root.0);
                assert!(r.complete,"{path}: {:?}",r.limitations);assert!(collector::verify_sources(&r).is_ok());
            }
            symlink("/proc/self/cmdline",f.0.join("pseudo.sh")).unwrap();assert!(!f.text("sh ./pseudo.sh").complete);
            let fifo=f.0.join("pipe.sh");let name=std::ffi::CString::new(fifo.to_string_lossy().as_bytes()).unwrap();
            assert_eq!(unsafe{libc::mkfifo(name.as_ptr(),0o600)},0);assert!(!f.text("sh ./pipe.sh").complete);
        }
        let mut lines=String::new();for i in 0..34{f.put(&format!("{i}.sh"),"echo x");lines.push_str(&format!(". ./{i}.sh\n"));}assert!(!f.text(&lines).complete);
        #[cfg(unix)] {use std::os::unix::fs::symlink;f.put("real.sh","echo ok");symlink(f.0.join("real.sh"),f.0.join("link.sh")).unwrap();assert!(f.text("sh ./link.sh").complete);}
    }
    #[test]
    fn source_hash_revalidation_and_json_no_content(){
        let f=Fixture::new();let r=f.script("getprop ro.product.model\n");assert!(collector::verify_sources(&r).is_ok());
        let json=r.to_json();assert!(json["sources"].as_array().unwrap().iter().all(|s|s.get("text").is_none()));
        assert!(r.sources.iter().all(|s|s.digest.len()==64));f.put("main.sh","stop fixture\n");assert!(collector::verify_sources(&r).is_err());
        let r=f.text("dd of=/dev/block/boot; eval \"$UNKNOWN\"");assert!(!r.complete);assert_eq!(r.risk,Risk::Critical);
    }
}
'''

def main():
    with tempfile.TemporaryDirectory(prefix="csu-script-analysis-") as temp:
        directory = Path(temp)
        (directory / "Cargo.toml").write_text('''[package]
name = "csu-script-analysis-tests"
version = "0.0.0"
edition = "2024"
[dependencies]
serde_json = "1"
sha256 = "1"
libc = "0.2"
''', encoding="utf-8")
        source = directory / "src"
        source.mkdir()
        production = ROOT / "userspace/csud/src/script_review"
        modules = "\n".join('#[path = ' + '"' + (production / (name + '.rs')).as_posix() + '"]\nmod ' + name + ';' for name in ("model", "analysis", "collector"))
        (source / "lib.rs").write_text('#![allow(dead_code)]\n' + modules + RUST_TESTS, encoding="utf-8")
        env = os.environ.copy()
        env.setdefault("CARGO_TARGET_DIR", "/tmp/csu-script-analysis-target")
        subprocess.run(["cargo", "test", "--offline", "--manifest-path", str(directory / "Cargo.toml"), "--", "--nocapture"], check=True, env=env, timeout=240)
        if os.environ.get("CSU_SCRIPT_CLIPPY") == "1":
            subprocess.run(["cargo", "clippy", "--offline", "--manifest-path", str(directory / "Cargo.toml"), "--all-targets", "--", "-D", "warnings"], check=True, env=env, timeout=240)
        print("SCRIPT_ANALYSIS_OK: 12 production-parser test groups; no script execution")

if __name__ == "__main__":
    main()
