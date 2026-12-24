//! `softkeystore`: command-line access to the software keystore, for backup
//! apps and the companion app. Runs as root.

mod identity;
mod keys;
mod packages;

use std::process::ExitCode;

const USAGE: &str = "\
usage: softkeystore <command> [args]

  status [--user N] [package...]
      For each app (default: every app with keys): its counts of software
      and hardware keys, as `package software hardware`.
  export [--user N] <file> (--all | package...)
      Write the apps' software keys to <file>. Hardware keys are skipped.
  import [--user N] <file> [package...]
      Store the apps' keys from <file> (default: all in the file) under each
      app's current uid. A key with the same alias is replaced.
  identity export <file>
      Write the identity (creating it if it does not exist yet). Every
      software key on this device opens only with it.
  identity import <file> [--force]
      Install a backed-up identity and restart keystore2. Refused while any
      software key exists, since those keys would become unreadable.
  identity fingerprint
      Print the SHA-256 fingerprint of the current identity, without creating
      one if none exists yet.

--user N selects the Android user (default 0).
";

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    match run(args) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("softkeystore: {e}");
            ExitCode::FAILURE
        }
    }
}

/// Removes `--user N` from `args`, returning N (default 0).
fn take_user(args: &mut Vec<String>) -> Result<u32, String> {
    match args.iter().position(|a| a == "--user") {
        None => Ok(0),
        Some(i) => {
            let v = args.get(i + 1).ok_or("--user needs a number")?;
            let user = v.parse().map_err(|_| format!("bad --user {v:?}"))?;
            args.drain(i..=i + 1);
            Ok(user)
        }
    }
}

fn take_flag(args: &mut Vec<String>, flag: &str) -> bool {
    match args.iter().position(|a| a == flag) {
        Some(i) => {
            args.remove(i);
            true
        }
        None => false,
    }
}

fn run(mut args: Vec<String>) -> Result<(), String> {
    if args.is_empty() {
        print!("{USAGE}");
        return Err("no command".into());
    }
    let command = args.remove(0);
    match command.as_str() {
        "status" => {
            let user = take_user(&mut args)?;
            status(user, &args)
        }
        "export" => {
            let user = take_user(&mut args)?;
            let all = take_flag(&mut args, "--all");
            let (file, pkgs) = args.split_first().ok_or("export needs a file")?;
            if all == !pkgs.is_empty() {
                return Err("export needs either --all or package names".into());
            }
            export(user, file, if all { None } else { Some(pkgs) })
        }
        "import" => {
            let user = take_user(&mut args)?;
            let (file, pkgs) = args.split_first().ok_or("import needs a file")?;
            import(user, file, pkgs)
        }
        "identity" => {
            let force = take_flag(&mut args, "--force");
            match args.as_slice() {
                [sub, file] if sub == "export" => identity::export(file),
                [sub, file] if sub == "import" => identity::import(file, force),
                [sub] if sub == "fingerprint" => {
                    println!("{}", identity::fingerprint()?);
                    Ok(())
                }
                _ => Err("usage: identity (export <file> | import <file> [--force] | fingerprint)".into()),
            }
        }
        "help" | "--help" | "-h" => {
            print!("{USAGE}");
            Ok(())
        }
        other => Err(format!("unknown command {other:?} (see `softkeystore help`)")),
    }
}

fn status(user: u32, pkgs: &[String]) -> Result<(), String> {
    let map = packages::load()?;
    let db = keys::open()?;
    let targets: Vec<String> = if pkgs.is_empty() { map.with_keys(&db, user)? } else { pkgs.to_vec() };
    for pkg in targets {
        let uid = map.uid(&pkg, user)?;
        let (mut soft, mut hard) = (0, 0);
        for (_, kind) in keys::keys_of(&db, uid)? {
            match kind {
                keys::Kind::Software(_) => soft += 1,
                keys::Kind::Hardware => hard += 1,
            }
        }
        println!("{pkg} {soft} {hard}");
    }
    Ok(())
}

fn export(user: u32, file: &str, pkgs: Option<&[String]>) -> Result<(), String> {
    let map = packages::load()?;
    let db = keys::open()?;
    let targets = match pkgs {
        Some(p) => p.to_vec(),
        None => map.with_keys(&db, user)?,
    };
    let mut out = keys::new_file();
    let mut total = 0;
    for pkg in targets {
        let uid = map.uid(&pkg, user)?;
        let soft: Vec<keys::Key> = keys::keys_of(&db, uid)?
            .into_iter()
            .filter_map(|(_, k)| match k {
                keys::Kind::Software(k) => Some(k),
                keys::Kind::Hardware => None,
            })
            .collect();
        if !soft.is_empty() {
            total += soft.len();
            out.packages.insert(pkg, soft);
        }
    }
    let json = serde_json::to_vec_pretty(&out).map_err(|e| e.to_string())?;
    identity::write_atomic(file, &json, 0o600)?;
    eprintln!("exported {total} key(s) of {} app(s)", out.packages.len());
    Ok(())
}

fn import(user: u32, file: &str, pkgs: &[String]) -> Result<(), String> {
    let text = std::fs::read_to_string(file).map_err(|e| format!("{file}: {e}"))?;
    let data = keys::parse_file(&text)?;
    let map = packages::load()?;
    let mut db = keys::open()?;
    let targets: Vec<&String> =
        if pkgs.is_empty() { data.packages.keys().collect() } else { pkgs.iter().collect() };
    for pkg in targets {
        let Some(keys) = data.packages.get(pkg) else {
            eprintln!("{pkg}: no keys in {file}");
            continue;
        };
        let uid = map.uid(pkg, user)?;
        let replaced = keys::import(&mut db, uid, keys)?;
        eprintln!("{pkg}: imported {} key(s), replaced {replaced}", keys.len());
    }
    Ok(())
}
