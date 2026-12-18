#!/usr/bin/env python3
"""Run the production request store/source identity on isolated host fixtures (no device)."""
from pathlib import Path
import json
import os
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
MODULE = ROOT / "userspace/csud/src/script_review"

TESTS = r'''
#[cfg(test)]
mod integration {
    use super::{process, store::Store};
    use serde_json::{Value, json};
    use std::{fs, os::unix::fs::PermissionsExt};
    fn fixture() -> (tempfile::TempDir, Store) {
        let tmp=tempfile::tempdir().unwrap();
        fs::set_permissions(tmp.path(),fs::Permissions::from_mode(0o700)).unwrap();
        let store=Store::open(tmp.path()).unwrap();
        store.update(&["strategy=strict".into()]).unwrap();
        (tmp,store)
    }
    fn request(risk:&str,complete:bool)->Value {
        let p=process::capture(std::process::id(),Some(10123));
        json!({"created_at":1,"expires_at":super::store::now()+60,"source":p.to_json(),"digest":"d".repeat(64),
            "execution":{"program":"/data/private/query.sh","args":["SECRET=value"],"entry":"fixture"},
            "report":{"risk":risk,"complete":complete,"summary":"PRIVATE","sources":[{"text":"SECRET"}],"targets":["/secret"],"limitations":["/secret"],
             "findings":[{"kind":"query","source":"/secret","command":"SECRET","targets":["/secret"],"reason":"PRIVATE","scope":"app"}]}})
    }
    #[test] fn once_does_not_create_a_grant(){let (_t,s)=fixture();let id=s.publish(request("safe",true),&json!([])).unwrap();s.answer(&id,"allow",&"d".repeat(64),300,false).unwrap();assert!(s.grants().unwrap().is_empty());assert_eq!(s.decision(&id).unwrap().unwrap()["choice"],"allow");}
    #[test] fn first_answer_wins(){let (_t,s)=fixture();let id=s.publish(request("safe",true),&json!([])).unwrap();s.answer(&id,"deny",&"d".repeat(64),300,false).unwrap();assert!(s.answer(&id,"allow",&"d".repeat(64),300,false).is_err());}
    #[test] fn digest_and_expiry_are_authoritative(){let (_t,s)=fixture();let id=s.publish(request("safe",true),&json!([])).unwrap();assert!(s.answer(&id,"allow","other",1,false).is_err());let mut v=request("safe",true);v["expires_at"]=json!(0);let old=s.publish(v,&json!([])).unwrap();assert!(s.answer(&old,"allow",&"d".repeat(64),1,false).is_err());}
    #[test] fn unknown_cannot_gain_temporary_permission(){let (_t,s)=fixture();let id=s.publish(request("unknown",false),&json!([])).unwrap();assert!(s.answer(&id,"allow",&"d".repeat(64),300,false).is_err());assert!(s.answer(&id,"temporary",&"d".repeat(64),300,true).is_err());s.answer(&id,"allow",&"d".repeat(64),300,true).unwrap();}
    #[test] fn high_requires_explicit_ack(){let (_t,s)=fixture();let id=s.publish(request("high",true),&json!([])).unwrap();assert!(s.answer(&id,"allow",&"d".repeat(64),300,false).is_err());s.answer(&id,"allow",&"d".repeat(64),300,true).unwrap();}
    #[test] fn stale_process_cannot_be_approved(){let (_t,s)=fixture();let mut v=request("safe",true);v["source"]["start_ticks"]=json!(0);let id=s.publish(v,&json!([])).unwrap();assert!(s.answer(&id,"allow",&"d".repeat(64),300,false).is_err());}
    #[test] fn history_omits_private_sources_and_args(){let (_t,s)=fixture();let id=s.publish(request("safe",true),&json!([{"text":"SECRET"}])).unwrap();s.finish(&id,"allow","handoff_not_exit_status").unwrap();let text=s.history().unwrap()[0].to_string();assert!(!text.contains("SECRET"));assert!(!text.contains("PRIVATE"));assert!(!text.contains("/secret"));assert!(s.content(&id).is_err());assert!(s.pending().unwrap().is_empty());}
    #[test] fn temporary_grants_match_uid_and_digest(){let (_t,s)=fixture();let r=request("safe",true);s.grant(&r,30).unwrap();assert!(s.has_grant(Some(10123),&"d".repeat(64)).unwrap());assert!(!s.has_grant(Some(10124),&"d".repeat(64)).unwrap());assert!(!s.has_grant(Some(10123),&"e".repeat(64)).unwrap());let id=s.grants().unwrap()[0]["id"].as_str().unwrap().to_owned();s.revoke(&id).unwrap();assert!(s.grants().unwrap().is_empty());}
    #[test] fn corrupt_config_is_not_default_allow(){let (t,s)=fixture();let path=t.path().join("config.json");fs::write(&path,b"{}").unwrap();fs::set_permissions(path,fs::Permissions::from_mode(0o600)).unwrap();assert!(s.settings().is_err());}
    #[test] fn allowlist_is_validated_and_persisted(){
        let (_t,st)=fixture();
        assert_eq!(st.settings().unwrap()["allowlist"],json!([]));
        assert_eq!(st.settings().unwrap()["allow_system"],json!(true));
        st.update(&["allowlist=+10123".into(),"allowlist=+2000".into()]).unwrap();
        assert_eq!(st.settings().unwrap()["allowlist"],json!([10123,2000]));
        st.update(&["allowlist=+10123".into()]).unwrap();
        assert_eq!(st.settings().unwrap()["allowlist"],json!([10123,2000]));
        st.update(&["allowlist=-10123".into()]).unwrap();
        assert_eq!(st.settings().unwrap()["allowlist"],json!([2000]));
        st.update(&["allowlist=10124,10125,10124".into()]).unwrap();
        assert_eq!(st.settings().unwrap()["allowlist"],json!([10124,10125]));
        st.update(&["allow_system=0".into()]).unwrap();
        assert_eq!(st.settings().unwrap()["allow_system"],json!(false));
        st.update(&["allowlist=".into()]).unwrap();
        assert_eq!(st.settings().unwrap()["allowlist"],json!([]));
    }
    #[test] fn allowlist_rejects_root_and_garbage(){
        let (_t,st)=fixture();
        assert!(st.update(&["allowlist=+0".into()]).is_err());
        assert!(st.update(&["allowlist=+1000".into()]).is_err());
        assert!(st.update(&["allowlist=+abc".into()]).is_err());
        assert!(st.update(&["allow_system=yes".into()]).is_err());
        assert!(st.update(&["allowlist=+10123".into()]).is_ok());
    }
    #[test] fn unsafe_directories_are_rejected(){let t=tempfile::tempdir().unwrap();fs::set_permissions(t.path(),fs::Permissions::from_mode(0o777)).unwrap();assert!(Store::open(t.path()).is_err());}
    #[test] fn prompt_launch_uses_only_supported_flags(){
        let launches=crate::script_review::prompt_launches("rid",Some(10123));
        assert_eq!(launches.len(),2);
        let cmd=&launches[0];
        assert_eq!(cmd.program,"/system/bin/cmd");
        assert_eq!(cmd.args[0],"activity");
        assert_eq!(cmd.args[1],"start-activity");
        let at=|key:&str| cmd.args.iter().position(|a| a==key).map(|i| cmd.args[i+1].as_str());
        assert_eq!(at("--user"),Some("0"));
        assert_eq!(at("-n"),Some("fixture/.ui.screen.scriptreview.ScriptReviewActivity"));
        assert_eq!(at("--es"),Some("request_id"));
        assert_eq!(at("-f"),Some("0x10200000"));
        assert!(cmd.args.iter().any(|a| a=="rid"));
        assert!(cmd.args.iter().all(|a| !a.contains("new-task")));
        let am=&launches[1];
        assert_eq!(am.program,"/system/bin/am");
        assert_eq!(am.args[0],"start");
        assert!(am.args.iter().all(|a| !a.contains("new-task")));
        assert!(am.args.iter().any(|a| a=="0x10200000"));
    }
    #[test] fn prompt_launch_user_follows_uid(){
        let launches=crate::script_review::prompt_launches("x",Some(2010123));
        let at=launches[0].args.iter().position(|a| a=="--user").unwrap();
        assert_eq!(launches[0].args[at+1],"20");
        let launches=crate::script_review::prompt_launches("x",None);
        let at=launches[0].args.iter().position(|a| a=="--user").unwrap();
        assert_eq!(launches[0].args[at+1],"0");
    }
}
'''

def main():
    with tempfile.TemporaryDirectory(prefix="csu-script-review-") as d:
        path=Path(d)
        (path/"Cargo.toml").write_text('[package]\nname="script-review-fixture"\nversion="0.1.0"\nedition="2024"\n[dependencies]\nanyhow="1"\nserde_json="1"\nlibc="0.2"\ntempfile="3"\nsha256="1"\nlog="0.4"\n',encoding="utf-8")
        (path/"src").mkdir()
        source = 'mod csucalls { pub fn script_review_ctl<T>(_:u32,_:*mut T)->anyhow::Result<i32>{anyhow::bail!("no kernel in host fixture")} }\nmod defs { pub const DEFAULT_PACKAGE_NAME:&str="fixture"; }\n#[path='+json.dumps(str(MODULE/"mod.rs"))+']\nmod script_review;\nuse script_review::{process,store};\n'
        (path/"src/lib.rs").write_text(source+TESTS,encoding="utf-8")
        env=os.environ.copy()
        env["PATH"]=str(Path.home()/".cargo/bin")+os.pathsep+env.get("PATH","")
        subprocess.run(["cargo","test","--offline","--lib","--","--nocapture"],cwd=path,env=env,check=True,timeout=120)

if __name__=="__main__": main()
