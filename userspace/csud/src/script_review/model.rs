//! Stable, bounded local-review data. Content is never included by default.
use serde_json::{Value, json};

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Invocation {
    Command(String),
    Exec { program: String, args: Vec<String> },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Risk {
    Safe,
    Low,
    Medium,
    High,
    Critical,
    Unknown,
}
impl Risk {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Safe => "safe",
            Self::Low => "low",
            Self::Medium => "medium",
            Self::High => "high",
            Self::Critical => "critical",
            Self::Unknown => "unknown",
        }
    }
    pub fn rank(self) -> u8 {
        match self {
            Self::Safe | Self::Unknown => 0,
            Self::Low => 1,
            Self::Medium => 2,
            Self::High => 3,
            Self::Critical => 4,
        }
    }
}

#[derive(Clone, Debug)]
pub struct Finding {
    pub kind: String,
    pub risk: Risk,
    pub source: String,
    pub line: usize,
    pub command: String,
    pub targets: Vec<String>,
    pub reason: String,
    pub scope: String,
}
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Target {
    pub kind: String,
    pub value: String,
}
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SourceIdentity {
    pub dev: u64,
    pub ino: u64,
    pub size: u64,
    pub mtime_sec: i64,
    pub mtime_nsec: i64,
    pub ctime_sec: i64,
    pub ctime_nsec: i64,
}
#[derive(Clone, Debug)]
pub struct Source {
    pub path: String,
    pub kind: String,
    pub digest: String,
    pub text: Option<String>,
    pub status: String,
    pub bytes: usize,
    pub identity: Option<SourceIdentity>,
    /// Root used for namespace-relative reads; never substitute the daemon root.
    pub root: Option<String>,
}
#[derive(Clone, Debug)]
pub struct Report {
    pub risk: Risk,
    pub complete: bool,
    pub summary: String,
    pub findings: Vec<Finding>,
    pub targets: Vec<Target>,
    pub scopes: Vec<String>,
    pub sources: Vec<Source>,
    pub limitations: Vec<String>,
}
impl Default for Report {
    fn default() -> Self {
        Self {
            risk: Risk::Safe,
            complete: true,
            summary: String::new(),
            findings: Vec::new(),
            targets: Vec::new(),
            scopes: Vec::new(),
            sources: Vec::new(),
            limitations: Vec::new(),
        }
    }
}
impl Report {
    pub fn incomplete(&mut self, reason: impl Into<String>) {
        self.complete = false;
        let reason = reason.into();
        if !self.limitations.contains(&reason) && self.limitations.len() < 64 {
            self.limitations.push(reason);
        }
    }
    pub fn push(&mut self, finding: Finding) {
        if self.findings.len() >= 512 {
            self.incomplete("finding limit (512) reached");
            return;
        }
        for target in &finding.targets {
            let value = Target {
                kind: finding.kind.clone(),
                value: target.clone(),
            };
            if !self.targets.contains(&value) {
                self.targets.push(value);
            }
        }
        if !self.scopes.contains(&finding.scope) {
            self.scopes.push(finding.scope.clone());
        }
        self.findings.push(finding);
    }
    pub fn finish(&mut self) {
        if !self.complete {
            let reason = self
                .limitations
                .join("; ")
                .chars()
                .take(2048)
                .collect::<String>();
            if let Some(finding) = self.findings.iter_mut().find(|f| f.kind == "incomplete") {
                finding.reason = reason;
            } else {
                self.push(Finding {
                    kind: "incomplete".into(),
                    risk: Risk::Unknown,
                    source: "<coverage>".into(),
                    line: 1,
                    command: String::new(),
                    targets: Vec::new(),
                    reason,
                    scope: "incomplete".into(),
                });
            }
        }
        let known = self
            .findings
            .iter()
            .map(|f| f.risk)
            .max_by_key(|r| r.rank())
            .unwrap_or(Risk::Safe);
        self.risk = if !self.complete && known.rank() < Risk::High.rank() {
            Risk::Unknown
        } else {
            known
        };
        self.summary = format!(
            "Local static review: {} finding(s), {} source(s); {}. Effects are possible under the captured inputs, not runtime proof.",
            self.findings.len(),
            self.sources.len(),
            if self.complete {
                "supported syntax fully analyzed"
            } else {
                "incomplete; unresolved behavior remains"
            }
        );
        self.scopes.sort();
        self.scopes.dedup();
    }
    pub fn to_json(&self) -> Value {
        json!({
            "schema_version": 1,
            "risk": self.risk.as_str(), "complete": self.complete, "summary": self.summary,
            "findings": self.findings.iter().map(|f| json!({"kind":f.kind,"risk":f.risk.as_str(),"source":f.source,"line":f.line,"command":f.command,"targets":f.targets,"reason":f.reason,"scope":f.scope})).collect::<Vec<_>>(),
            "targets": self.targets.iter().map(|t| json!({"kind":t.kind,"value":t.value})).collect::<Vec<_>>(),
            "scopes": self.scopes,
            "sources": self.sources.iter().map(|s| json!({
                "path":s.path,"kind":s.kind,"digest":s.digest,"status":s.status,"bytes":s.bytes,"root":s.root,
                "identity":s.identity.as_ref().map(|i| json!({"dev":i.dev,"ino":i.ino,"size":i.size,"mtime_sec":i.mtime_sec,"mtime_nsec":i.mtime_nsec,"ctime_sec":i.ctime_sec,"ctime_nsec":i.ctime_nsec}))
            })).collect::<Vec<_>>(),
            "limitations":self.limitations,
        })
    }
}
