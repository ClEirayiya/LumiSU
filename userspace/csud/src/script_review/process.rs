//! Evidence about a caller, not a process-name allowlist.
use std::fs;
use std::io::{self, Read};
use std::path::PathBuf;

use serde_json::{Value, json};

#[derive(Clone, Debug)]
pub struct ProcessSource {
    pub pid: u32,
    pub uid: Option<u32>,
    pub effective_uid: Option<u32>,
    pub start_ticks: Option<u64>,
    pub origin_uid: Option<u32>,
    pub chain: Vec<Value>,
    pub complete: bool,
}

fn bounded(path: PathBuf) -> io::Result<String> {
    let mut text = String::new();
    fs::File::open(path)?
        .take(65_537)
        .read_to_string(&mut text)?;
    if text.len() > 65_536 {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "proc record too large",
        ));
    }
    Ok(text)
}

pub fn external_uid(uid: u32) -> bool {
    uid % 100_000 >= 10_000 || uid % 100_000 == 2_000
}

pub fn stat_identity(text: &str) -> Option<(u32, u64)> {
    // comm can contain spaces and ')'; fields after the LAST ')' are unambiguous.
    let rest: Vec<&str> = text
        .get(text.rfind(')')? + 1..)?
        .split_whitespace()
        .collect();
    Some((rest.get(1)?.parse().ok()?, rest.get(19)?.parse().ok()?))
}

pub fn boottime_offset_ns() -> io::Result<i128> {
    use std::os::unix::fs::MetadataExt;
    let current = fs::metadata("/proc/self/ns/time");
    let children = fs::metadata("/proc/self/ns/time_for_children");
    match (current, children) {
        (Ok(a), Ok(b)) if a.dev() == b.dev() && a.ino() == b.ino() => {}
        (Err(a), Err(b))
            if a.kind() == io::ErrorKind::NotFound && b.kind() == io::ErrorKind::NotFound =>
        {
            return Ok(0);
        }
        _ => {
            return Err(io::Error::new(
                io::ErrorKind::Unsupported,
                "broker current/child time namespaces differ",
            ));
        }
    }
    let text = match bounded(PathBuf::from("/proc/self/timens_offsets")) {
        Ok(text) => text,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(0),
        Err(e) => return Err(e),
    };
    let line = text
        .lines()
        .find(|line| line.split_whitespace().next() == Some("boottime"))
        .ok_or_else(|| {
            io::Error::new(
                io::ErrorKind::InvalidData,
                "missing boottime namespace offset",
            )
        })?;
    let mut parts = line.split_whitespace().skip(1);
    let seconds = parts.next().and_then(|v| v.parse::<i128>().ok());
    let nanos = parts.next().and_then(|v| v.parse::<i128>().ok());
    match (seconds, nanos) {
        (Some(s), Some(n)) if (0..1_000_000_000).contains(&n) => Ok(s * 1_000_000_000 + n),
        _ => Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "invalid time namespace offset",
        )),
    }
}

pub fn start_ticks(pid: u32) -> Option<u64> {
    stat_identity(&bounded(PathBuf::from(format!("/proc/{pid}/stat"))).ok()?)
        .map(|(_, start)| start)
}

pub fn capture(pid: u32, kernel_origin: Option<u32>) -> ProcessSource {
    let mut source = ProcessSource {
        pid,
        uid: None,
        effective_uid: None,
        start_ticks: start_ticks(pid),
        origin_uid: kernel_origin,
        chain: Vec::new(),
        complete: true,
    };
    let mut next = pid;
    let mut seen = Vec::new();
    while next > 0 && source.chain.len() < 32 {
        if seen.contains(&next) {
            source.complete = false;
            break;
        }
        seen.push(next);
        let base = PathBuf::from(format!("/proc/{next}"));
        let Some((parent, start)) = bounded(base.join("stat"))
            .ok()
            .and_then(|s| stat_identity(&s))
        else {
            source.complete = false;
            break;
        };
        let ids = bounded(base.join("status")).ok().and_then(|s| {
            s.lines().find_map(|line| {
                let mut values = line.strip_prefix("Uid:")?.split_whitespace();
                Some((
                    values.next()?.parse::<u32>().ok()?,
                    values.next()?.parse::<u32>().ok()?,
                ))
            })
        });
        let uid = ids.map(|(real, _)| real);
        if uid.is_none() {
            source.complete = false;
        }
        if next == pid {
            source.uid = uid;
            source.effective_uid = ids.map(|(_, effective)| effective);
        }
        if source.origin_uid.is_none() && uid.is_some_and(external_uid) {
            source.origin_uid = uid;
        }
        let executable = fs::read_link(base.join("exe"))
            .ok()
            .map(|p| p.to_string_lossy().into_owned());
        source.chain.push(
            json!({"pid":next,"ppid":parent,"uid":uid,"start_ticks":start,"executable":executable}),
        );
        if next == 1 {
            break;
        }
        next = parent;
    }
    if source.chain.len() == 32 && next > 1 {
        source.complete = false;
    }
    if source.start_ticks.is_none() || source.start_ticks != start_ticks(pid) {
        source.complete = false;
    }
    source
}

impl ProcessSource {
    pub fn external(&self) -> bool {
        self.origin_uid.is_some_and(external_uid)
    }
    pub fn to_json(&self) -> Value {
        let uid = self.origin_uid.or(self.uid);
        let kind = match uid {
            Some(u) if u % 100_000 == 2_000 => "terminal",
            Some(u) if external_uid(u) => "app",
            Some(_) if self.complete => "system",
            _ => "unknown",
        };
        json!({"kind":kind,"uid":uid,"effective_uid":self.effective_uid,"real_uid":self.uid,"pid":self.pid,
            "ppid":self.chain.first().and_then(|p|p.get("ppid")).cloned().unwrap_or(Value::Null),
            "start_ticks":self.start_ticks,"complete":self.complete,"chain":self.chain})
    }
}

pub fn request_process_alive(request: &Value) -> bool {
    let source = &request["source"];
    let Some(pid) = source["pid"].as_u64().and_then(|n| u32::try_from(n).ok()) else {
        return false;
    };
    let Some(expected) = source["start_ticks"].as_u64() else {
        return false;
    };
    start_ticks(pid) == Some(expected)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn source_is_uid_based_and_multiuser() {
        assert!(external_uid(10_123));
        assert!(external_uid(1_010_123));
        assert!(external_uid(2_000));
        assert!(external_uid(102_000));
        assert!(!external_uid(0));
        assert!(!external_uid(1_000));
    }
    #[test]
    fn malformed_stat_is_not_identity() {
        assert_eq!(stat_identity("12 (sh with ) in name) S 1"), None);
        assert_eq!(stat_identity("garbage"), None);
    }
    #[test]
    fn current_process_has_stable_identity() {
        let p = capture(std::process::id(), None);
        assert!(p.start_ticks.is_some());
        assert!(request_process_alive(&json!({"source":p.to_json()})));
    }
}
