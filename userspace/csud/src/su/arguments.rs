//! Pure su argument handling, shared with the host regression harness.
use getopts::{Fail, Matches, Options};

pub(super) struct ParsedArgs {
    pub matches: Matches,
    pub executable: Option<String>,
    pub exec_args: Option<Vec<String>>,
}

pub(super) fn options() -> Options {
    let mut opts = Options::new();
    opts.optopt(
        "c",
        "command",
        "pass COMMAND to the invoked shell",
        "COMMAND",
    );
    opts.optflag("h", "help", "display this help message and exit");
    opts.optflag("l", "login", "pretend the shell to be a login shell");
    opts.optflag(
        "p",
        "preserve-environment",
        "preserve the entire environment",
    );
    opts.optflag("k", "", "alias for -p (preserve the entire environment)");
    opts.optopt(
        "s",
        "shell",
        "use SHELL instead of the default /system/bin/sh",
        "SHELL",
    );
    opts.optflag("v", "version", "display version number and exit");
    opts.optflag("V", "", "display version code and exit");
    opts.optflag(
        "M",
        "mount-master",
        "force run in the global mount namespace",
    );
    opts.optopt("g", "group", "Specify the primary group", "GROUP");
    opts.optmulti(
        "G",
        "supp-group",
        "Specify a supplementary group. The first specified supplementary group is also used as a primary group if the option -g is not specified.",
        "GROUP",
    );
    opts.optflag("W", "no-wrapper", "don't use csu fd wrapper");
    opts.optflag(
        "",
        "csu-no-new-privs",
        "Prevent this process (and its children) from privilege re-escalation via LumiSU",
    );
    opts.optopt("Z", "context", "Specify the SELinux context", "CONTEXT");
    opts
}

/// Separate su options/user from a direct executable without inspecting command data.
/// The literal -c keeps its historical behavior: all remaining tokens form one command.
/// Other getopts forms (including --command and -cCOMMAND) keep their single operand.
pub(super) fn parse(argv: &[String], opts: &Options) -> Result<ParsedArgs, Fail> {
    let mut option_args = Vec::new();
    let mut executable = None;
    let mut exec_args = None;
    let mut options_ended = false;
    let mut login_marker = false;
    let mut user_seen = false;
    let mut at = 1;

    while let Some(arg) = argv.get(at) {
        if options_ended || !arg.starts_with('-') || arg == "-" {
            if !user_seen && !login_marker && arg == "-" {
                login_marker = true;
            } else if user_seen {
                executable = Some(arg.clone());
                exec_args = Some(argv[at + 1..].to_vec());
                break;
            } else {
                user_seen = true;
            }
            option_args.push(arg.clone());
            at += 1;
            continue;
        }
        if arg == "--" {
            option_args.push(arg.clone());
            options_ended = true;
            at += 1;
            continue;
        }

        // Only rewrite option tokens, never a shell/context operand or target argv.
        let option = match arg.as_str() {
            "-cn" => "-Z",
            "-mm" => "-M",
            _ => arg.as_str(),
        };
        option_args.push(option.to_owned());
        at += 1;
        if option == "-c" {
            if at < argv.len() {
                option_args.push(argv[at..].join(" "));
            }
            break;
        }
        if takes_next_value(option)
            && let Some(value) = argv.get(at)
        {
            option_args.push(value.clone());
            at += 1;
        }
    }

    Ok(ParsedArgs {
        matches: opts.parse(&option_args)?,
        executable,
        exec_args,
    })
}

fn takes_next_value(option: &str) -> bool {
    if let Some(long) = option.strip_prefix("--") {
        return matches!(
            long,
            "command" | "shell" | "group" | "supp-group" | "context"
        );
    }
    let short = option.trim_start_matches('-');
    for (offset, flag) in short.char_indices() {
        if matches!(flag, 'c' | 's' | 'g' | 'G' | 'Z') {
            return offset + flag.len_utf8() == short.len();
        }
    }
    false
}
