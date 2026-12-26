# AGENTS.md

- Use Conventional Commits for all commit messages.
- Write the minimum code that does what was asked; no unrequested features or refactors.
- If you hit a non-obvious trap that cost you failed attempts and can't be inferred from the code or config, add ONE short bullet for it under "Traps" and mention it in your reply. Never add what reading the code would tell you.

## Traps

- The blob marker (`SKSkey\0\x01`), the keys file and the identity end up in users' backups. Treat their formats as user data: never change them in a way older backups or older modules can't read.
- Every new file operation keystore2 does under `/data/misc/keystore/softkeystore` may need a rule in `module/sepolicy.rule`. Denials fail silently and new keys quietly go to hardware; test on a phone with no identity yet, because the `softkeystore` command (running as root) creates it otherwise.
- libsu's root shell is shared: never `exit` in a script (run it in `( … )`), and stderr is dropped unless you pass both lists to `.to(out, err)`.
- The module zip must stay byte-identical for the same commit: no timestamps, build paths or other per-build data in it.
- A push to `master` that changes `version.properties` or `CHANGELOG.md` publishes a release once `CHANGELOG.md` has a section for that version. Never bump either unless asked.
- `third_party/` is vendored: document every change to it in `third_party/UPSTREAM.md`.
