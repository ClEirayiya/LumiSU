//! Bounded shell syntax/effect analysis; no execution, networking or filesystem I/O.
use super::model::{Finding, Invocation, Report, Risk};
use std::collections::{BTreeMap, BTreeSet};
use std::path::{Component, Path, PathBuf};
pub const MAX_DEPTH: usize = 4;
const MAX_NODES: usize = 4096;
const MAX_TOKENS: usize = 32768;
pub trait SnapshotReader {
    fn read_script(&mut self, path: &Path) -> Result<(String, String), String>;
}
#[derive(Clone, Debug)]
enum Part {
    Text(String),
    Var(String, bool),
    Sub(String),
    Glob(String),
    Unknown(String),
}
#[derive(Clone, Debug)]
struct Word {
    parts: Vec<Part>,
    raw: String,
    line: usize,
}
impl Word {
    fn literal(&self) -> Option<String> {
        self.parts
            .iter()
            .map(|p| {
                if let Part::Text(s) = p {
                    Some(s.as_str())
                } else {
                    None
                }
            })
            .collect::<Option<Vec<_>>>()
            .map(|v| v.concat())
    }
}
#[derive(Clone, Debug)]
struct Here {
    body: String,
    quoted: bool,
    line: usize,
}
#[derive(Clone, Debug)]
enum TokenKind {
    Word(Word),
    Op(String, Option<Here>),
}
#[derive(Clone, Debug)]
struct Token {
    kind: TokenKind,
    start: usize,
    end: usize,
}
impl Token {
    fn op(&self) -> Option<&str> {
        if let TokenKind::Op(s, _) = &self.kind {
            Some(s)
        } else {
            None
        }
    }
    fn word(&self) -> Option<&Word> {
        if let TokenKind::Word(w) = &self.kind {
            Some(w)
        } else {
            None
        }
    }
    fn keyword(&self, s: &str) -> bool {
        self.word().is_some_and(|w| w.raw == s)
    }
}
struct Lexer {
    chars: Vec<char>,
    at: usize,
    line: usize,
    errors: Vec<String>,
}
impl Lexer {
    fn new(text: &str) -> Self {
        Self {
            chars: text.chars().collect(),
            at: 0,
            line: 1,
            errors: Vec::new(),
        }
    }
    fn peek(&self) -> Option<char> {
        self.chars.get(self.at).copied()
    }
    fn take(&mut self) -> Option<char> {
        let c = self.peek()?;
        self.at += 1;
        if c == '\n' {
            self.line += 1;
        }
        Some(c)
    }
    fn starts(&self, s: &str) -> bool {
        self.chars.len() - self.at >= s.chars().count()
            && self.chars[self.at..]
                .iter()
                .copied()
                .zip(s.chars())
                .all(|(a, b)| a == b)
    }
    fn text(&self, a: usize, b: usize) -> String {
        self.chars[a..b].iter().collect()
    }
    fn sub(&mut self, closing: char) -> String {
        let start = self.at;
        let mut depth = 1usize;
        let mut quote = None;
        while let Some(c) = self.take() {
            if c == '\\' {
                self.take();
                continue;
            }
            if let Some(q) = quote {
                if c == q {
                    quote = None;
                }
                continue;
            }
            if c == '\'' || c == '"' {
                quote = Some(c);
                continue;
            }
            if closing == ')' && c == '(' {
                depth += 1;
            }
            if c == closing {
                depth -= 1;
                if depth == 0 {
                    return self.text(start, self.at - 1);
                }
            }
        }
        self.errors.push("unterminated command substitution".into());
        self.text(start, self.at)
    }
    fn dollar(&mut self, parts: &mut Vec<Part>, quoted: bool) {
        self.take();
        if self.peek() == Some('(') {
            self.take();
            let text = self.sub(')');
            if text.starts_with('(') {
                parts.push(Part::Unknown(format!("arithmetic expansion: {text}")));
            } else {
                parts.push(Part::Sub(text));
            }
        } else if self.peek() == Some('{') {
            self.take();
            let start = self.at;
            while self.peek().is_some_and(|c| c != '}') {
                self.take();
            }
            let name = self.text(start, self.at);
            if self.take().is_none() {
                self.errors.push("unterminated parameter expansion".into());
            }
            if !name.is_empty()
                && name
                    .chars()
                    .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '@' || c == '#')
            {
                parts.push(Part::Var(name, quoted));
            } else {
                parts.push(Part::Unknown(format!("parameter expansion: {name}")));
            }
        } else {
            let start = self.at;
            if self
                .peek()
                .is_some_and(|c| c.is_ascii_digit() || "@*#?$!-".contains(c))
            {
                self.take();
            } else {
                while self
                    .peek()
                    .is_some_and(|c| c.is_ascii_alphanumeric() || c == '_')
                {
                    self.take();
                }
            }
            if start == self.at {
                parts.push(Part::Text("$".into()));
            } else {
                parts.push(Part::Var(self.text(start, self.at), quoted));
            }
        }
    }
    fn word(&mut self) -> Word {
        let start = self.at;
        let line = self.line;
        let mut parts = Vec::new();
        let mut text = String::new();
        while let Some(c) = self.peek() {
            if c.is_whitespace() || ";&|<>(){}".contains(c) {
                break;
            }
            match c {
                '\\' => {
                    self.take();
                    match self.take() {
                        Some('\n') => {}
                        Some(c) => text.push(c),
                        None => self.errors.push("trailing escape".into()),
                    }
                }
                '\'' => {
                    self.take();
                    while self.peek().is_some_and(|c| c != '\'') {
                        if let Some(c) = self.take() {
                            text.push(c);
                        }
                    }
                    if self.take().is_none() {
                        self.errors.push("unterminated single quote".into());
                    }
                }
                '"' => {
                    self.take();
                    while let Some(q) = self.peek() {
                        if q == '"' {
                            break;
                        }
                        if q == '$' || q == char::from(96) {
                            if !text.is_empty() {
                                parts.push(Part::Text(std::mem::take(&mut text)));
                            }
                            if q == '$' {
                                self.dollar(&mut parts, true);
                            } else {
                                self.take();
                                parts.push(Part::Sub(self.sub(char::from(96))));
                            }
                        } else if q == '\\' {
                            self.take();
                            match self.peek() {
                                Some('\n') => {
                                    self.take();
                                }
                                Some(c)
                                    if c == '$' || c == char::from(96) || c == '"' || c == '\\' =>
                                {
                                    self.take();
                                    text.push(c);
                                }
                                _ => text.push('\\'),
                            }
                        } else if let Some(c) = self.take() {
                            text.push(c);
                        }
                    }
                    if self.take().is_none() {
                        self.errors.push("unterminated double quote".into());
                    }
                }
                '$' => {
                    if !text.is_empty() {
                        parts.push(Part::Text(std::mem::take(&mut text)));
                    }
                    self.dollar(&mut parts, false);
                }
                c if c == char::from(96) => {
                    if !text.is_empty() {
                        parts.push(Part::Text(std::mem::take(&mut text)));
                    }
                    self.take();
                    parts.push(Part::Sub(self.sub(char::from(96))));
                }
                '*' | '?' | '[' => {
                    if !text.is_empty() {
                        parts.push(Part::Text(std::mem::take(&mut text)));
                    }
                    self.take();
                    parts.push(Part::Glob(c.to_string()));
                }
                _ => {
                    self.take();
                    text.push(c);
                }
            }
        }
        if !text.is_empty() || parts.is_empty() {
            parts.push(Part::Text(text));
        }
        Word {
            parts,
            raw: self.text(start, self.at),
            line,
        }
    }
    fn lex(mut self) -> (Vec<Token>, Vec<String>) {
        let mut out: Vec<Token> = Vec::new();
        let mut pending: Vec<(usize, String, bool, bool)> = Vec::new();
        let mut heredoc: Option<(usize, bool)> = None;
        while let Some(c) = self.peek() {
            if out.len() >= MAX_TOKENS {
                self.errors.push("token limit reached".into());
                break;
            }
            if c == ' ' || c == '\t' || c == '\r' {
                self.take();
                continue;
            }
            if c == '\\' && self.chars.get(self.at + 1) == Some(&'\n') {
                self.take();
                self.take();
                continue;
            }
            if c == '#' {
                while self.peek().is_some_and(|c| c != '\n') {
                    self.take();
                }
                continue;
            }
            let start = self.at;
            if c == '\n' {
                self.take();
                out.push(Token {
                    kind: TokenKind::Op(";".into(), None),
                    start,
                    end: self.at,
                });
                for (index, delimiter, quoted, tabs) in std::mem::take(&mut pending) {
                    let line = self.line;
                    let mut body = String::new();
                    let mut found = false;
                    while self.peek().is_some() {
                        let a = self.at;
                        while self.peek().is_some_and(|c| c != '\n') {
                            self.take();
                        }
                        let mut s = self.text(a, self.at);
                        if tabs {
                            s = s.trim_start_matches('\t').into();
                        }
                        let newline = self.take().is_some();
                        if s == delimiter {
                            found = true;
                            break;
                        }
                        body.push_str(&s);
                        if newline {
                            body.push('\n');
                        }
                    }
                    if !found {
                        self.errors
                            .push(format!("unterminated here-document {delimiter}"));
                    }
                    if let TokenKind::Op(_, ref mut h) = out[index].kind {
                        *h = Some(Here { body, quoted, line });
                    }
                }
                continue;
            }
            if ";&|<>(){}".contains(c) {
                let op = [
                    "<<-", "<<<", ">>", ">|", ">&", "<&", "<>", "<<", "&&", "||", "&>", ";;",
                ]
                .iter()
                .find(|s| self.starts(s))
                .copied()
                .map_or_else(|| c.to_string(), str::to_string);
                for _ in op.chars() {
                    self.take();
                }
                let index = out.len();
                if op == "<<" || op == "<<-" {
                    heredoc = Some((index, op == "<<-"));
                }
                out.push(Token {
                    kind: TokenKind::Op(op, None),
                    start,
                    end: self.at,
                });
                continue;
            }
            let word = self.word();
            if let Some((index, tabs)) = heredoc.take() {
                if let Some(delimiter) = word.literal() {
                    pending.push((index, delimiter, word.raw.contains(['\'', '"', '\\']), tabs));
                } else {
                    self.errors
                        .push("non-literal here-document delimiter".into());
                }
            }
            out.push(Token {
                kind: TokenKind::Word(word),
                start,
                end: self.at,
            });
        }
        if !pending.is_empty() {
            self.errors.push("missing here-document body".into());
        }
        (out, self.errors)
    }
}
#[derive(Clone, Debug)]
struct Redir {
    fd: u32,
    op: String,
    target: Word,
    here: Option<Here>,
}
#[derive(Clone, Debug)]
struct Simple {
    words: Vec<Word>,
    redirs: Vec<Redir>,
    line: usize,
    text: String,
}
#[derive(Clone, Debug)]
enum Node {
    Simple(Simple),
    Group(Vec<Node>, bool),
    Branch(Vec<Vec<Node>>),
    Function(String, Vec<Node>),
    Loop(String, Vec<Word>, Vec<Node>),
    Boundary,
    Gap(String),
}
struct Parser {
    tokens: Vec<Token>,
    at: usize,
    depth: usize,
}
impl Parser {
    fn keyword(&self, s: &str) -> bool {
        self.tokens.get(self.at).is_some_and(|t| t.keyword(s))
    }
    fn op(&self, s: &str) -> bool {
        self.tokens.get(self.at).and_then(Token::op) == Some(s)
    }
    fn skip_sep(&mut self) {
        while self.op(";") || self.op("&&") || self.op("||") || self.op("|") || self.op("&") {
            self.at += 1;
        }
    }
    fn list(&mut self, stops: &[&str]) -> Vec<Node> {
        self.depth += 1;
        if self.depth > 32 {
            self.at = self.tokens.len();
            return vec![Node::Gap("syntax nesting limit".into())];
        }
        let mut nodes = Vec::new();
        self.skip_sep();
        while self.at < self.tokens.len() && !stops.iter().any(|s| self.keyword(s) || self.op(s)) {
            let old = self.at;
            nodes.push(self.node());
            if self.at == old {
                self.at += 1;
                nodes.push(Node::Gap("unparsed token".into()));
            }
            let flow = self.op("&&") || self.op("||") || self.op("|") || self.op("&");
            self.skip_sep();
            if flow {
                nodes.push(Node::Boundary);
                if self.at == self.tokens.len() {
                    nodes.push(Node::Gap(
                        "control operator has no following command".into(),
                    ));
                }
            }
        }
        self.depth -= 1;
        nodes
    }
    fn expected(&mut self, s: &str, nodes: &mut Vec<Node>) {
        if self.keyword(s) || self.op(s) {
            self.at += 1;
        } else {
            nodes.push(Node::Gap(format!("missing {s}")));
        }
    }
    fn node(&mut self) -> Node {
        if self.keyword("if") {
            self.at += 1;
            let cond = self.list(&["then"]);
            let mut branches = vec![cond];
            let mut errors = Vec::new();
            self.expected("then", &mut errors);
            branches.push(self.list(&["elif", "else", "fi"]));
            while self.keyword("elif") {
                self.at += 1;
                branches.push(self.list(&["then"]));
                self.expected("then", &mut errors);
                branches.push(self.list(&["elif", "else", "fi"]));
            }
            if self.keyword("else") {
                self.at += 1;
                branches.push(self.list(&["fi"]));
            }
            self.expected("fi", &mut errors);
            branches.push(errors);
            return Node::Branch(branches);
        }
        if self.keyword("for") {
            self.at += 1;
            let name = self
                .tokens
                .get(self.at)
                .and_then(Token::word)
                .and_then(Word::literal)
                .unwrap_or_default();
            self.at += 1;
            let mut values = Vec::new();
            if self.keyword("in") {
                self.at += 1;
                while let Some(w) = self.tokens.get(self.at).and_then(Token::word) {
                    values.push(w.clone());
                    self.at += 1;
                }
            }
            self.skip_sep();
            let mut errors = Vec::new();
            self.expected("do", &mut errors);
            let mut body = self.list(&["done"]);
            self.expected("done", &mut errors);
            body.extend(errors);
            return Node::Loop(name, values, body);
        }
        if self.keyword("while") || self.keyword("until") {
            self.at += 1;
            let mut body = self.list(&["do"]);
            self.expected("do", &mut body);
            body.extend(self.list(&["done"]));
            self.expected("done", &mut body);
            body.push(Node::Gap(
                "while/until iteration and state are dynamic".into(),
            ));
            return Node::Branch(vec![body]);
        }
        if self.keyword("case") {
            while self.at < self.tokens.len() && !self.keyword("esac") {
                self.at += 1;
            }
            if self.keyword("esac") {
                self.at += 1;
            }
            return Node::Gap("case syntax is outside the supported subset".into());
        }
        if self.op("(") || self.op("{") {
            let sub = self.op("(");
            self.at += 1;
            let close = if sub { ")" } else { "}" };
            let mut body = self.list(&[close]);
            self.expected(close, &mut body);
            return Node::Group(body, sub);
        }
        if let Some(name) = self
            .tokens
            .get(self.at)
            .and_then(Token::word)
            .and_then(Word::literal)
            && self.tokens.get(self.at + 1).and_then(Token::op) == Some("(")
            && self.tokens.get(self.at + 2).and_then(Token::op) == Some(")")
        {
            self.at += 3;
            if self.op("{") {
                self.at += 1;
                let mut body = self.list(&["}"]);
                self.expected("}", &mut body);
                return if valid_name(&name) {
                    Node::Function(name, body)
                } else {
                    Node::Gap("invalid function name".into())
                };
            }
            return Node::Gap("function body is not a brace group".into());
        }
        let start = self.at;
        let mut words = Vec::new();
        let mut redirs = Vec::new();
        let line = self
            .tokens
            .get(self.at)
            .and_then(Token::word)
            .map_or(1, |w| w.line);
        loop {
            let mut fd = None;
            if let Some(w) = self.tokens.get(self.at).and_then(Token::word)
                && let Some(next) = self.tokens.get(self.at + 1)
                && is_redir(next.op().unwrap_or(""))
                && self.tokens[self.at].end == next.start
            {
                fd = w.literal().and_then(|v| v.parse::<u32>().ok());
            }
            if fd.is_some() {
                self.at += 1;
            }
            if let Some(Token {
                kind: TokenKind::Op(op, here),
                ..
            }) = self.tokens.get(self.at)
            {
                if is_redir(op) {
                    let op = op.clone();
                    let here = here.clone();
                    self.at += 1;
                    if let Some(target) = self.tokens.get(self.at).and_then(Token::word) {
                        redirs.push(Redir {
                            fd: fd.unwrap_or(u32::from(!op.starts_with('<'))),
                            op,
                            target: target.clone(),
                            here,
                        });
                        self.at += 1;
                        continue;
                    }
                    return Node::Gap("redirection missing its target".into());
                }
                break;
            }
            if let Some(w) = self.tokens.get(self.at).and_then(Token::word) {
                words.push(w.clone());
                self.at += 1;
            } else {
                break;
            }
        }
        let text = self.tokens[start..self.at]
            .iter()
            .map(|t| match &t.kind {
                TokenKind::Word(w) => w.raw.clone(),
                TokenKind::Op(s, _) => s.clone(),
            })
            .collect::<Vec<_>>()
            .join(" ");
        Node::Simple(Simple {
            words,
            redirs,
            line,
            text,
        })
    }
}
fn is_redir(s: &str) -> bool {
    matches!(
        s,
        ">" | ">>" | ">|" | ">&" | "<&" | "<" | "<>" | "<<" | "<<-" | "<<<" | "&>"
    )
}
#[derive(Clone, Default)]
struct Context {
    cwd: PathBuf,
    vars: BTreeMap<String, String>,
    functions: BTreeMap<String, Vec<Node>>,
    args: Vec<String>,
    modified: BTreeSet<PathBuf>,
}
struct Engine<'a, R: SnapshotReader> {
    reader: &'a mut R,
    report: Report,
    nodes: usize,
    active: Vec<String>,
}
pub fn analyze<R: SnapshotReader>(invocation: &Invocation, cwd: &Path, reader: &mut R) -> Report {
    let mut e = Engine {
        reader,
        report: Report::default(),
        nodes: 0,
        active: Vec::new(),
    };
    let mut context = Context {
        cwd: cwd.to_path_buf(),
        ..Context::default()
    };
    match invocation {
        Invocation::Command(text) => e.text("<command>", text, &mut context, 0),
        Invocation::Exec { program, args } => {
            let command = std::iter::once(program.as_str())
                .chain(args.iter().map(String::as_str))
                .collect::<Vec<_>>()
                .join(" ");
            e.command("<exec>", 1, &command, program, args, &[], &mut context, 0);
        }
    }
    e.report.limitations.push("Command-name semantics assume standard system tools; PATH, aliases and executable identity are not verified by static parsing.".into());
    e.report.finish();
    e.report
}
fn normalize(path: &Path, cwd: &Path) -> PathBuf {
    let path = if path.is_absolute() {
        path.to_path_buf()
    } else {
        cwd.join(path)
    };
    let mut out = PathBuf::new();
    for component in path.components() {
        match component {
            Component::CurDir => {}
            Component::ParentDir => {
                out.pop();
            }
            other => out.push(other.as_os_str()),
        }
    }
    out
}

impl<R: SnapshotReader> Engine<'_, R> {
    #[allow(clippy::too_many_arguments)]
    fn add(
        &mut self,
        kind: &str,
        risk: Risk,
        source: &str,
        line: usize,
        command: &str,
        targets: Vec<String>,
        reason: &str,
    ) {
        let scope = if targets.is_empty() {
            kind.to_string()
        } else {
            format!("{kind}:{}", targets.join("|"))
        };
        self.report.push(Finding {
            kind: kind.into(),
            risk,
            source: source.into(),
            line,
            command: command.chars().take(512).collect(),
            targets,
            reason: reason.into(),
            scope,
        });
    }
    fn unknown(&mut self, source: &str, line: usize, command: &str, reason: &str) {
        self.report.incomplete(format!("{source}:{line}: {reason}"));
        self.add(
            "dynamic",
            Risk::Unknown,
            source,
            line,
            command,
            Vec::new(),
            reason,
        );
    }
    fn text(&mut self, source: &str, text: &str, ctx: &mut Context, depth: usize) {
        if depth > MAX_DEPTH {
            self.unknown(source, 1, "", "analysis depth limit reached");
            return;
        }
        if text.len() > 65536 || text.contains('\0') {
            self.unknown(source, 1, "", "script exceeds 64 KiB or contains NUL");
            return;
        }
        let (tokens, errors) = Lexer::new(text).lex();
        for error in errors {
            self.unknown(source, 1, "", &error);
        }
        let nodes = Parser {
            tokens,
            at: 0,
            depth: 0,
        }
        .list(&[]);
        self.walk(source, &nodes, ctx, depth);
    }
    fn walk(&mut self, source: &str, nodes: &[Node], ctx: &mut Context, depth: usize) {
        for node in nodes {
            self.nodes += 1;
            if self.nodes > MAX_NODES {
                self.unknown(source, 1, "", "command node limit reached");
                return;
            }
            match node {
                Node::Boundary => {
                    ctx.vars.clear();
                    ctx.functions.clear();
                }
                Node::Gap(reason) => {
                    self.unknown(source, 1, "", reason);
                    ctx.vars.clear();
                }
                Node::Simple(s) => self.simple(source, s, ctx, depth),
                Node::Group(body, sub) => {
                    if *sub {
                        let mut child = ctx.clone();
                        self.walk(source, body, &mut child, depth);
                        ctx.modified.extend(child.modified);
                    } else {
                        self.walk(source, body, ctx, depth);
                    }
                }
                Node::Branch(branches) => {
                    let mut states = Vec::new();
                    for branch in branches {
                        let mut child = ctx.clone();
                        self.walk(source, branch, &mut child, depth);
                        ctx.modified.extend(child.modified.clone());
                        states.push(child);
                    }
                    ctx.vars
                        .retain(|k, v| states.iter().all(|s| s.vars.get(k) == Some(v)));
                    ctx.functions.clear();
                }
                Node::Function(name, body) => {
                    ctx.functions.insert(name.clone(), body.clone());
                }
                Node::Loop(name, values, body) => {
                    let expanded = values
                        .iter()
                        .map(|w| self.expand(source, w, ctx, depth, false))
                        .collect::<Option<Vec<_>>>();
                    if let Some(values) = expanded.filter(|v| !v.is_empty() && v.len() <= 16) {
                        for value in values {
                            ctx.vars.insert(name.clone(), value);
                            self.walk(source, body, ctx, depth);
                        }
                    } else {
                        self.unknown(source, 1, "", "loop values are not a bounded literal list");
                        ctx.vars.remove(name);
                        self.walk(source, body, ctx, depth);
                        ctx.vars.clear();
                    }
                }
            }
        }
    }
    fn expand(
        &mut self,
        source: &str,
        word: &Word,
        ctx: &mut Context,
        depth: usize,
        assignment: bool,
    ) -> Option<String> {
        let mut out = String::new();
        let mut known = true;
        for part in &word.parts {
            match part {
                Part::Text(s) => out.push_str(s),
                Part::Glob(s) if assignment => out.push_str(s),
                Part::Glob(_) => known = false,
                Part::Var(name, quoted) => {
                    let value = if name == "#" {
                        Some(ctx.args.len().to_string())
                    } else if let Ok(index) = name.parse::<usize>() {
                        if index == 0 {
                            Some(source.into())
                        } else {
                            ctx.args.get(index - 1).cloned()
                        }
                    } else {
                        ctx.vars.get(name).cloned()
                    };
                    if let Some(value) = value {
                        if !assignment
                            && !*quoted
                            && (value.chars().any(char::is_whitespace)
                                || value.contains(['*', '?', '[']))
                        {
                            known = false;
                        } else {
                            out.push_str(&value);
                        }
                    } else {
                        known = false;
                    }
                }
                Part::Sub(text) => {
                    let mut child = ctx.clone();
                    self.text(source, text, &mut child, depth + 1);
                    ctx.modified.extend(child.modified);
                    self.unknown(
                        source,
                        word.line,
                        &word.raw,
                        "command substitution output is not evaluated",
                    );
                    known = false;
                }
                Part::Unknown(reason) => {
                    self.unknown(source, word.line, &word.raw, reason);
                    known = false;
                }
            }
        }
        if known { Some(out) } else { None }
    }
    fn simple(&mut self, source: &str, s: &Simple, ctx: &mut Context, depth: usize) {
        let mut assignments = Vec::new();
        let mut start = 0;
        for word in &s.words {
            let Some((name, _)) = word.raw.split_once('=') else {
                break;
            };
            if !valid_name(name) {
                break;
            }
            if matches!(name, "PATH" | "IFS" | "ENV" | "BASH_ENV" | "SHELLOPTS") {
                self.unknown(
                    source,
                    word.line,
                    &s.text,
                    "assignment changes shell resolution or startup semantics",
                );
            }
            let mut value = word.clone();
            if let Some(Part::Text(first)) = value.parts.first_mut() {
                if let Some(rest) = first.strip_prefix(&format!("{name}=")) {
                    *first = rest.into();
                } else {
                    break;
                }
            } else {
                break;
            }
            assignments.push((
                name.to_string(),
                self.expand(source, &value, ctx, depth, true),
            ));
            start += 1;
        }
        let mut values = Vec::new();
        for word in &s.words[start..] {
            if word.parts.len() == 1 && matches!(&word.parts[0],Part::Var(name,true)if name=="@") {
                values.extend(ctx.args.iter().cloned().map(Some));
            } else {
                values.push(self.expand(source, word, ctx, depth, false));
            }
        }
        let mut fd_targets: BTreeMap<u32, String> = BTreeMap::new();
        let mut inputs = Vec::new();
        for redir in &s.redirs {
            if redir.op == "<<" || redir.op == "<<-" {
                if let Some(here) = &redir.here {
                    if !here.quoted {
                        self.here_expansions(source, here, ctx, depth);
                    }
                    inputs.push(("here".to_string(), here.body.clone(), here.quoted));
                } else {
                    self.unknown(source, s.line, &s.text, "here-document body unavailable");
                }
                continue;
            }
            let target = self.expand(source, &redir.target, ctx, depth, false);
            let Some(mut target) = target else {
                self.unknown(source, s.line, &s.text, "dynamic redirection target");
                continue;
            };
            if redir.op == ">&" || redir.op == "<&" {
                if target == "-" {
                    fd_targets.remove(&redir.fd);
                } else if let Ok(fd) = target.parse::<u32>() {
                    if let Some(value) = fd_targets.get(&fd).cloned() {
                        fd_targets.insert(redir.fd, value);
                    } else {
                        fd_targets.remove(&redir.fd);
                    }
                } else {
                    self.unknown(
                        source,
                        s.line,
                        &s.text,
                        "unsupported descriptor duplication",
                    );
                }
                continue;
            }
            if redir.op == "<<<" {
                self.unknown(
                    source,
                    s.line,
                    &s.text,
                    "here-string extension is unsupported",
                );
                continue;
            }
            if let Some(fd) = fd_alias(&target) {
                if let Some(value) = fd_targets.get(&fd) {
                    target.clone_from(value);
                } else {
                    self.unknown(
                        source,
                        s.line,
                        &s.text,
                        "inherited descriptor target is unknown",
                    );
                    continue;
                }
            }
            let path = normalize(Path::new(&target), &ctx.cwd);
            let target = path.to_string_lossy().into_owned();
            fd_targets.insert(redir.fd, target.clone());
            if redir.op == "<" {
                inputs.push(("file".into(), target.clone(), true));
                self.add(
                    "query",
                    Risk::Safe,
                    source,
                    s.line,
                    &s.text,
                    vec![target],
                    "reads redirected input",
                );
            } else {
                self.write_target(
                    source,
                    s.line,
                    &s.text,
                    &target,
                    "shell output redirection",
                    ctx,
                );
                if redir.op == "<>" {
                    inputs.push(("file".into(), target, true));
                }
            }
        }
        if values.is_empty() {
            for (name, value) in assignments {
                if let Some(value) = value {
                    ctx.vars.insert(name, value);
                } else {
                    ctx.vars.remove(&name);
                }
            }
            return;
        }
        let Some(program) = values.remove(0) else {
            self.unknown(source, s.line, &s.text, "dynamic command name");
            ctx.vars.clear();
            return;
        };
        let args = values
            .iter()
            .map(|v| v.clone().unwrap_or_else(|| "<unresolved>".into()))
            .collect::<Vec<_>>();
        let all_known = values.iter().all(Option::is_some);
        let mut child = ctx.clone();
        for (name, value) in assignments {
            if let Some(value) = value {
                child.vars.insert(name, value);
            } else {
                child.vars.remove(&name);
            }
        }
        let query = is_output_only(&program);
        if !all_known && !query {
            self.unknown(
                source,
                s.line,
                &s.text,
                "one or more arguments are not statically resolved",
            );
        }
        if !all_known
            && matches!(
                base(&program),
                "sh" | "ash"
                    | "dash"
                    | "mksh"
                    | "bash"
                    | "eval"
                    | "."
                    | "source"
                    | "busybox"
                    | "toybox"
                    | "env"
                    | "command"
                    | "exec"
            )
        {
            return;
        }
        // Shell state commands act in the current context; prefix assignments are child-local.
        if matches!(
            program.as_str(),
            "export" | "local" | "readonly" | "unset" | "cd" | "set" | "." | "source" | "eval"
        ) {
            self.command(
                source, s.line, &s.text, &program, &args, &inputs, ctx, depth,
            );
        } else {
            self.command(
                source, s.line, &s.text, &program, &args, &inputs, &mut child, depth,
            );
            ctx.modified.extend(child.modified);
        }
        if let Some(target) = fd_targets.get(&1)
            && program == "dd"
            && !args.iter().any(|a| a.starts_with("of="))
        {
            self.write_target(
                source,
                s.line,
                &s.text,
                target,
                "dd writes redirected stdout",
                ctx,
            );
        }
    }
    fn here_expansions(&mut self, source: &str, here: &Here, ctx: &mut Context, depth: usize) {
        // In a here-document only expansions execute; ordinary body words are data.
        let mut lex = Lexer::new(&here.body);
        while let Some(c) = lex.peek() {
            if c == '$' {
                let mut parts = Vec::new();
                lex.dollar(&mut parts, true);
                let word = Word {
                    parts,
                    raw: String::new(),
                    line: here.line,
                };
                self.expand(source, &word, ctx, depth, false);
            } else if c == char::from(96) {
                lex.take();
                let text = lex.sub(char::from(96));
                let mut child = ctx.clone();
                self.text(source, &text, &mut child, depth + 1);
                ctx.modified.extend(child.modified);
                self.unknown(
                    source,
                    here.line,
                    "",
                    "here-document substitution output unknown",
                );
            } else if c == '\\' {
                lex.take();
                lex.take();
            } else {
                lex.take();
            }
        }
        for error in lex.errors {
            self.unknown(source, here.line, "", &error);
        }
    }
    #[allow(clippy::too_many_arguments)]
    fn load(
        &mut self,
        source: &str,
        line: usize,
        command: &str,
        path: &str,
        args: &[String],
        ctx: &mut Context,
        depth: usize,
        sourced: bool,
    ) {
        if depth >= MAX_DEPTH {
            self.unknown(
                source,
                line,
                command,
                "script inclusion depth limit reached",
            );
            return;
        }
        // Parent traversal is resolved by openat2 after symlinks, not lexically.
        let input_path = Path::new(path);
        let path = if input_path
            .components()
            .any(|c| matches!(c, Component::ParentDir))
        {
            if input_path.is_absolute() {
                input_path.to_path_buf()
            } else {
                ctx.cwd.join(input_path)
            }
        } else {
            normalize(input_path, &ctx.cwd)
        };
        if ctx.modified.iter().any(|changed| path.starts_with(changed)) {
            self.unknown(
                source,
                line,
                command,
                "referenced script was generated or modified; disk snapshot is stale",
            );
            return;
        }
        if !ctx.modified.is_empty() {
            self.unknown(
                source,
                line,
                command,
                "prior filesystem mutations may alias this script; source contents are not proven",
            );
            return;
        }
        let name = path.to_string_lossy().into_owned();
        self.add(
            "multifile",
            Risk::Safe,
            source,
            line,
            command,
            vec![name.clone()],
            if sourced {
                "sources a local script in the current shell"
            } else {
                "executes a local script in a child shell"
            },
        );
        if self.active.contains(&name) {
            self.unknown(source, line, command, "script inclusion cycle");
            return;
        }
        match self.reader.read_script(&path) {
            Ok((label, text)) => {
                self.active.push(name);
                if sourced {
                    let previous = ctx.args.clone();
                    if !args.is_empty() {
                        ctx.args = args.to_vec();
                    }
                    self.text(&label, &text, ctx, depth + 1);
                    ctx.args = previous;
                } else {
                    let mut child = ctx.clone();
                    child.args = args.to_vec();
                    self.text(&label, &text, &mut child, depth + 1);
                    ctx.modified.extend(child.modified);
                }
                self.active.pop();
            }
            Err(reason) => self.unknown(source, line, command, &reason),
        }
    }
    fn write_target(
        &mut self,
        source: &str,
        line: usize,
        command: &str,
        target: &str,
        reason: &str,
        ctx: &mut Context,
    ) {
        if target == "/dev/null" {
            return;
        }
        if target.contains("<unresolved>")
            || fd_alias(target).is_some()
            || matches!(target, "/dev/stdout" | "/dev/stderr" | "/dev/stdin")
        {
            self.unknown(
                source,
                line,
                command,
                "write target or descriptor is unresolved",
            );
            return;
        }
        let path = normalize(Path::new(target), &ctx.cwd);
        let target = path.to_string_lossy().into_owned();
        ctx.modified.insert(path);
        let block = is_block(&target);
        let risk = if block {
            Risk::Critical
        } else if target.starts_with("/sys/")
            || target.starts_with("/proc/")
            || target.starts_with("/system/")
        {
            Risk::High
        } else {
            Risk::Low
        };
        self.add(
            if block { "partition" } else { "modify" },
            risk,
            source,
            line,
            command,
            vec![target],
            reason,
        );
    }
    #[allow(clippy::too_many_arguments)]
    fn command(
        &mut self,
        source: &str,
        line: usize,
        text: &str,
        program: &str,
        args: &[String],
        inputs: &[(String, String, bool)],
        ctx: &mut Context,
        depth: usize,
    ) {
        if depth > MAX_DEPTH {
            self.unknown(source, line, text, "command nesting depth limit reached");
            return;
        }
        if let Some(body) = ctx.functions.get(program).cloned() {
            self.unknown(
                source,
                line,
                text,
                "function call scope and early returns are conservatively approximated",
            );
            let mut child = ctx.clone();
            child.args = args.to_vec();
            self.walk(source, &body, &mut child, depth + 1);
            ctx.modified.extend(child.modified);
            ctx.vars.clear();
            return;
        }
        let name = base(program);
        if name == "printf" && args.first().is_some_and(|a| a == "-v") {
            self.unknown(
                source,
                line,
                text,
                "printf variable assignment extension is unsupported",
            );
            ctx.vars.clear();
            return;
        }
        if program.contains('/')
            && !trusted_path(program)
            && !matches!(
                name,
                "sh" | "ash" | "bash" | "dash" | "mksh" | "busybox" | "toybox"
            )
        {
            self.load(source, line, text, program, args, ctx, depth, false);
            return;
        }
        match name {
            "sh" | "ash" | "dash" | "mksh" | "bash" => {
                let mut index = 0;
                let mut inline = false;
                while let Some(arg) = args.get(index) {
                    if arg == "--" {
                        index += 1;
                        break;
                    }
                    if !arg.starts_with('-') || arg == "-" {
                        break;
                    }
                    if arg == "-c"
                        || arg.len() > 2
                            && arg.starts_with('-')
                            && arg.ends_with('c')
                            && arg[1..].chars().all(|c| "ceinxuvf".contains(c))
                    {
                        inline = true;
                        index += 1;
                        break;
                    }
                    if !arg[1..].chars().all(|c| "einxuvf".contains(c)) {
                        self.unknown(source, line, text, "unsupported shell flag");
                        return;
                    }
                    index += 1;
                }
                if inline {
                    if let Some(script) = args.get(index) {
                        let mut child = ctx.clone();
                        child.args = args.get(index + 2..).unwrap_or(&[]).to_vec();
                        self.text(source, script, &mut child, depth + 1);
                        ctx.modified.extend(child.modified);
                    } else {
                        self.unknown(source, line, text, "shell -c has no payload");
                    }
                } else if let Some(path) = args.get(index).filter(|s| s.as_str() != "-") {
                    self.load(
                        source,
                        line,
                        text,
                        path,
                        &args[index + 1..],
                        ctx,
                        depth,
                        false,
                    );
                } else if let Some((kind, body, quoted)) = inputs.last() {
                    if kind == "file" {
                        self.load(source, line, text, body, &[], ctx, depth, false);
                    } else if *quoted
                        || !body
                            .chars()
                            .any(|c| c == '$' || c == char::from(96) || c == '\\')
                    {
                        let mut child = ctx.clone();
                        self.text(source, body, &mut child, depth + 1);
                        ctx.modified.extend(child.modified);
                    } else {
                        self.unknown(
                            source,
                            line,
                            text,
                            "expanded stdin script cannot be reconstructed exactly",
                        );
                    }
                } else {
                    self.unknown(
                        source,
                        line,
                        text,
                        "shell stdin or pipeline content is unavailable",
                    );
                }
            }
            "." | "source" => {
                if let Some(path) = args.first() {
                    if !path.contains('/') {
                        self.unknown(
                            source,
                            line,
                            text,
                            "source filename depends on an unrecorded PATH search",
                        );
                    }
                    self.load(source, line, text, path, &args[1..], ctx, depth, true);
                } else {
                    self.unknown(source, line, text, "source has no file");
                }
            }
            "eval" => {
                self.text(source, &args.join(" "), ctx, depth + 1);
            }
            "busybox" | "toybox" => {
                if let Some(applet) = args.first().filter(|s| !s.starts_with('-')) {
                    self.command(
                        source,
                        line,
                        text,
                        applet,
                        &args[1..],
                        inputs,
                        ctx,
                        depth + 1,
                    );
                } else {
                    self.unknown(source, line, text, "multicall applet is not explicit");
                }
            }
            "env" => {
                let mut child = ctx.clone();
                let mut at = 0;
                if args.first().is_some_and(|v| v == "-i") {
                    child.vars.clear();
                    at += 1;
                }
                while let Some((key, value)) = args.get(at).and_then(|s| s.split_once('=')) {
                    if !valid_name(key) {
                        break;
                    }
                    child.vars.insert(key.into(), value.into());
                    if matches!(key, "PATH" | "IFS" | "ENV" | "BASH_ENV") {
                        self.unknown(
                            source,
                            line,
                            text,
                            "environment changes executable or shell resolution",
                        );
                    }
                    at += 1;
                }
                if let Some(cmd) = args.get(at).filter(|s| !s.starts_with('-')) {
                    self.command(
                        source,
                        line,
                        text,
                        cmd,
                        &args[at + 1..],
                        inputs,
                        &mut child,
                        depth + 1,
                    );
                    ctx.modified.extend(child.modified);
                } else {
                    self.unknown(source, line, text, "unsupported env wrapper");
                }
            }
            "command" | "exec" | "nohup" => {
                let offset = usize::from(args.first().is_some_and(|a| a == "--"));
                if args.first().is_some_and(|a| a == "-v" || a == "-V") {
                    self.add(
                        "query",
                        Risk::Safe,
                        source,
                        line,
                        text,
                        Vec::new(),
                        "queries command resolution",
                    );
                } else if let Some(cmd) = args.get(offset).filter(|a| !a.starts_with('-')) {
                    self.command(
                        source,
                        line,
                        text,
                        cmd,
                        &args[offset + 1..],
                        inputs,
                        ctx,
                        depth + 1,
                    );
                } else {
                    self.unknown(source, line, text, "unsupported command wrapper");
                }
            }
            "export" | "local" | "readonly" => {
                for arg in args {
                    if let Some((key, value)) = arg.split_once('=') {
                        if valid_name(key) {
                            if value.contains("<unresolved>") {
                                ctx.vars.remove(key);
                            } else {
                                ctx.vars.insert(key.into(), value.into());
                            }
                            if key == "IFS" || key == "PATH" {
                                self.unknown(
                                    source,
                                    line,
                                    text,
                                    "custom IFS/PATH changes resolution semantics",
                                );
                            }
                        }
                    } else if !valid_name(arg) {
                        self.unknown(source, line, text, "unsupported variable declaration");
                    }
                }
            }
            "unset" => {
                for key in args {
                    ctx.vars.remove(key);
                    ctx.functions.remove(key);
                }
            }
            "set" => {
                if args.first().is_some_and(|s| s == "--") {
                    ctx.args = args[1..].to_vec();
                } else {
                    self.unknown(
                        source,
                        line,
                        text,
                        "shell option changes are outside the subset",
                    );
                }
            }
            "cd" => {
                if let Some(path) = args.first().filter(|s| s.as_str() != "-") {
                    ctx.cwd = normalize(Path::new(path), &ctx.cwd);
                }
                self.unknown(
                    source,
                    line,
                    text,
                    "cd success and directory identity are not verified",
                );
            }
            "dd" => {
                let mut output = None;
                let mut input = None;
                for arg in args {
                    if let Some(v) = arg.strip_prefix("of=") {
                        output = Some(v);
                    }
                    if let Some(v) = arg.strip_prefix("if=") {
                        input = Some(v);
                    }
                }
                if let Some(input) = input {
                    self.add(
                        "query",
                        Risk::Safe,
                        source,
                        line,
                        text,
                        vec![input.into()],
                        "dd reads its input; input is not a write target",
                    );
                }
                if let Some(output) = output {
                    self.write_target(
                        source,
                        line,
                        text,
                        output,
                        "dd output operand writes this target",
                        ctx,
                    );
                } else {
                    self.add(
                        "query",
                        Risk::Safe,
                        source,
                        line,
                        text,
                        Vec::new(),
                        "dd has no explicit output file; redirections analyzed separately",
                    );
                }
            }
            "tee" => {
                for target in args.iter().filter(|v| !v.starts_with('-')) {
                    self.write_target(
                        source,
                        line,
                        text,
                        target,
                        "tee writes an output operand",
                        ctx,
                    );
                }
            }
            "cp" | "mv" | "install" => {
                if args.iter().any(|s| {
                    s == "-t" || s == "--target-directory" || s.starts_with("--target-directory=")
                }) {
                    self.unknown(
                        source,
                        line,
                        text,
                        "target-directory option requires separate operand semantics",
                    );
                } else if let Some(target) = args.last().filter(|v| !v.starts_with('-')) {
                    self.write_target(
                        source,
                        line,
                        text,
                        target,
                        "copy/move destination operand",
                        ctx,
                    );
                    if name == "mv" {
                        ctx.modified.extend(
                            args.iter()
                                .filter(|v| !v.starts_with('-'))
                                .map(|v| normalize(Path::new(v), &ctx.cwd)),
                        );
                    }
                } else {
                    self.unknown(source, line, text, "missing copy destination");
                }
            }
            "rm" | "mkdir" | "rmdir" | "touch" | "truncate" => {
                self.add(
                    "modify",
                    Risk::Medium,
                    source,
                    line,
                    text,
                    args.iter()
                        .filter(|v| !v.starts_with('-'))
                        .cloned()
                        .collect(),
                    "changes filesystem entries or content",
                );
                for arg in args.iter().filter(|v| !v.starts_with('-')) {
                    ctx.modified.insert(normalize(Path::new(arg), &ctx.cwd));
                }
            }
            "setprop" | "resetprop" => {
                let operands = args
                    .iter()
                    .filter(|v| !v.starts_with('-'))
                    .cloned()
                    .collect::<Vec<_>>();
                let write = name == "setprop"
                    || operands.len() > 1
                    || args.iter().any(|a| a == "--delete" || a == "-f");
                self.add(
                    "props",
                    if write { Risk::Medium } else { Risk::Safe },
                    source,
                    line,
                    text,
                    operands.first().cloned().into_iter().collect(),
                    if write {
                        "writes or deletes a system property"
                    } else {
                        "queries system properties"
                    },
                );
                if operands.first().is_some_and(|s| s == "sys.powerctl") {
                    self.add(
                        "services",
                        Risk::Critical,
                        source,
                        line,
                        text,
                        vec!["sys.powerctl".into()],
                        "requests a power state change",
                    );
                }
            }
            "settings" => {
                let at = if args.first().is_some_and(|a| a == "--user") {
                    2
                } else {
                    0
                };
                let action = args.get(at).map_or("", String::as_str);
                let write = matches!(action, "put" | "delete" | "reset");
                if !write && !matches!(action, "get" | "list") {
                    self.unknown(source, line, text, "unknown settings subcommand");
                    return;
                }
                self.add(
                    "props",
                    if write { Risk::Medium } else { Risk::Safe },
                    source,
                    line,
                    text,
                    args.get(at + 1..).unwrap_or(&[]).to_vec(),
                    if write {
                        "modifies Android settings"
                    } else {
                        "queries Android settings"
                    },
                );
            }
            "chmod" | "chown" | "chgrp" | "restorecon" | "setfacl" | "setenforce" => {
                let operands = args
                    .iter()
                    .filter(|a| !a.starts_with('-'))
                    .cloned()
                    .collect::<Vec<_>>();
                let high = name == "setenforce"
                    || operands.first().is_some_and(|a| a == "777" || a == "0777");
                let skip = usize::from(matches!(name, "chmod" | "chown" | "chgrp"));
                self.add(
                    "permissions",
                    if high { Risk::High } else { Risk::Medium },
                    source,
                    line,
                    text,
                    operands.into_iter().skip(skip).collect(),
                    "changes access control or security metadata",
                );
            }
            "start" | "stop" | "restart" | "reboot" | "poweroff" | "shutdown" | "insmod"
            | "modprobe" | "rmmod" => {
                self.add(
                    "services",
                    if matches!(name, "reboot" | "poweroff" | "shutdown") {
                        Risk::Critical
                    } else {
                        Risk::High
                    },
                    source,
                    line,
                    text,
                    args.to_vec(),
                    "changes a service, kernel module, or power state",
                );
            }
            "service" if args.first().is_some_and(|a| a == "list" || a == "check") => {
                self.add(
                    "query",
                    Risk::Safe,
                    source,
                    line,
                    text,
                    args.to_vec(),
                    "queries service registry",
                );
            }
            "svc" | "am" | "pm" | "cmd" => {
                let action = args.first().map_or("", String::as_str);
                let query = (name == "pm" && matches!(action, "list" | "path"))
                    || (name == "am" && action == "get-current-user")
                    || (name == "cmd"
                        && action == "package"
                        && args.get(1).is_some_and(|a| a == "list" || a == "path"));
                if query {
                    self.add(
                        "query",
                        Risk::Safe,
                        source,
                        line,
                        text,
                        args.to_vec(),
                        "recognized Android query subcommand",
                    );
                } else {
                    self.add(
                        "services",
                        Risk::High,
                        source,
                        line,
                        text,
                        args.to_vec(),
                        "Android service/package action",
                    );
                    self.unknown(
                        source,
                        line,
                        text,
                        "full Binder subcommand semantics are not modeled",
                    );
                }
            }
            "curl" | "wget" | "nc" | "netcat" | "ssh" | "scp" | "sftp" => {
                self.add(
                    "network",
                    Risk::Medium,
                    source,
                    line,
                    text,
                    Vec::new(),
                    "network communication; response and remote effects are not evaluated",
                );
                for (index, arg) in args.iter().enumerate() {
                    if matches!(arg.as_str(), "-o" | "--output" | "--output-document")
                        || (name == "wget" && arg == "-O")
                    {
                        if let Some(path) = args.get(index + 1) {
                            if path != "-" {
                                self.write_target(
                                    source,
                                    line,
                                    text,
                                    path,
                                    "network output file",
                                    ctx,
                                );
                            }
                        } else {
                            self.unknown(source, line, text, "network output filename missing");
                        }
                    } else if let Some(path) = arg
                        .strip_prefix("--output=")
                        .or_else(|| arg.strip_prefix("--output-document="))
                        .or_else(|| {
                            if name == "curl" && arg.len() > 2 {
                                arg.strip_prefix("-o")
                            } else if name == "wget" && arg.len() > 2 {
                                arg.strip_prefix("-O")
                            } else {
                                None
                            }
                        })
                    {
                        if path != "-" {
                            self.write_target(source, line, text, path, "network output file", ctx);
                        }
                    } else if arg == "-O" && name == "curl" {
                        self.unknown(
                            source,
                            line,
                            text,
                            "remote filename determines a local output path",
                        );
                    } else if matches!(arg.as_str(), "-K" | "--config") {
                        self.unknown(
                            source,
                            line,
                            text,
                            "network tool loads uncollected configuration",
                        );
                    }
                }
            }
            "mount" | "umount" => {
                if name == "mount" && args.is_empty() {
                    self.add(
                        "query",
                        Risk::Safe,
                        source,
                        line,
                        text,
                        Vec::new(),
                        "lists mounts",
                    );
                } else {
                    self.add(
                        "modify",
                        Risk::High,
                        source,
                        line,
                        text,
                        args.to_vec(),
                        "changes the mount namespace; not necessarily a raw partition write",
                    );
                }
            }
            "fastboot" => {
                if args
                    .first()
                    .is_some_and(|a| matches!(a.as_str(), "devices" | "getvar" | "--version"))
                {
                    self.add(
                        "query",
                        Risk::Safe,
                        source,
                        line,
                        text,
                        args.to_vec(),
                        "queries bootloader state",
                    );
                } else if let Some(at) = args
                    .iter()
                    .position(|a| matches!(a.as_str(), "flash" | "erase" | "format"))
                {
                    if let Some(target) = args.get(at + 1) {
                        self.add(
                            "partition",
                            Risk::Critical,
                            source,
                            line,
                            text,
                            vec![target.clone()],
                            "bootloader partition write command",
                        );
                    } else {
                        self.unknown(source, line, text, "partition command has no target");
                    }
                } else {
                    self.unknown(source, line, text, "unknown fastboot subcommand");
                }
            }
            "sgdisk" | "fdisk" | "sfdisk" | "parted" | "wipefs" | "mkfs" | "mke2fs"
            | "blkdiscard" | "fsck" | "e2fsck" | "resize2fs" | "tune2fs" => {
                let action = args.first().map_or("", String::as_str);
                let read = args.len() <= 2
                    && match name {
                        "fdisk" => action == "-l",
                        "sfdisk" => action == "--dump",
                        "sgdisk" => matches!(action, "-p" | "--print"),
                        "wipefs" => matches!(action, "-n" | "--no-act"),
                        _ => false,
                    };
                if read {
                    self.add(
                        "query",
                        Risk::Safe,
                        source,
                        line,
                        text,
                        args.to_vec(),
                        "explicit partition metadata query",
                    );
                } else if let Some(target) = args.iter().find(|a| is_block(a)) {
                    self.write_target(
                        source,
                        line,
                        text,
                        target,
                        "partition/filesystem tool writes metadata",
                        ctx,
                    );
                } else {
                    self.unknown(
                        source,
                        line,
                        text,
                        "partition tool target or mode is unresolved",
                    );
                }
            }
            "getprop" => {
                self.add(
                    "props",
                    Risk::Safe,
                    source,
                    line,
                    text,
                    args.to_vec(),
                    "queries system properties",
                );
            }
            "return" | "exit" | "break" | "continue" => {
                self.unknown(
                    source,
                    line,
                    text,
                    "early control flow is conservatively approximated",
                );
            }
            _ if is_output_only(program) => {
                self.add(
                    "query",
                    Risk::Safe,
                    source,
                    line,
                    text,
                    Vec::new(),
                    "recognized read/output command; redirections are analyzed separately",
                );
            }
            _ if name.starts_with("mkfs.") => {
                if let Some(target) = args.iter().find(|a| is_block(a)) {
                    self.write_target(
                        source,
                        line,
                        text,
                        target,
                        "creates filesystem metadata",
                        ctx,
                    );
                } else {
                    self.unknown(source, line, text, "filesystem target unresolved");
                }
            }
            _ if program.contains('/')
                || std::path::Path::new(program)
                    .extension()
                    .is_some_and(|ext| ext.eq_ignore_ascii_case("sh")) =>
            {
                self.load(source, line, text, program, args, ctx, depth, false);
            }
            _ => {
                self.unknown(
                    source,
                    line,
                    text,
                    "unrecognized executable or command semantics",
                );
                ctx.vars.clear();
            }
        }
    }
}
fn base(program: &str) -> &str {
    program.rsplit('/').next().unwrap_or(program)
}
fn trusted_path(program: &str) -> bool {
    Path::new(program).parent().is_some_and(|p| {
        matches!(
            p.to_str(),
            Some("/system/bin" | "/system/xbin" | "/vendor/bin")
        )
    })
}
fn valid_name(name: &str) -> bool {
    !name.is_empty()
        && name
            .chars()
            .next()
            .is_some_and(|c| c.is_ascii_alphabetic() || c == '_')
        && name.chars().all(|c| c.is_ascii_alphanumeric() || c == '_')
}
fn is_output_only(program: &str) -> bool {
    matches!(
        base(program),
        ":" | "true"
            | "false"
            | "echo"
            | "printf"
            | "pwd"
            | "id"
            | "uname"
            | "whoami"
            | "getenforce"
            | "getprop"
            | "ls"
            | "cat"
            | "stat"
            | "readlink"
            | "head"
            | "tail"
            | "wc"
            | "cut"
            | "tr"
            | "grep"
            | "ps"
            | "df"
            | "du"
            | "test"
            | "["
    )
}
fn is_block(path: &str) -> bool {
    [
        "/dev/block/",
        "/dev/disk/",
        "/dev/sd",
        "/dev/mmcblk",
        "/dev/nvme",
        "/dev/loop",
        "/dev/dm-",
        "/dev/ufs",
        "/dev/ublkb",
    ]
    .iter()
    .any(|prefix| path.starts_with(prefix))
}
fn fd_alias(path: &str) -> Option<u32> {
    path.strip_prefix("/proc/self/fd/")
        .or_else(|| path.strip_prefix("/dev/fd/"))
        .and_then(|s| s.parse().ok())
}
