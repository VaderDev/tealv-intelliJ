Type: task
Status: resolved
Blocked by: 04

## What

Make debugging visible to users once ticket 04 works in the IDE. See [spec.md](../spec.md).

- `README.md` feature list and a short "Debugging" section: what the host application must do (link emmy_core,
  `tcpListen` and wait, run `.tl` through `tl.loader()`, the snippet for a plain `lua` host), the "Teal" run
  configuration (host, port, source root), what gets downloaded (emmylua_dap, version, from where, into which folder),
  offline placement, the limits (a Lua plugin's own `.lua` breakpoints reach a Teal session only on LSP4IJ
  0.30.2+; precompiled `.lua` not mapped back; the host must be started first, until ticket 06).
- `plugin.xml` `<description>`.
- Third-party notice: emmylua_dap (MIT) is fetched, not bundled; say so next to the other notices.
- The release's `changeNotes` line comes with the version bump, not here (CLAUDE.md, Releases).

## Decisions (settled, don't re-open)

- Spec decisions.

## Verify

- Text matches the behavior seen in ticket 04's IDE run.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes.

## Comments

**2026-12-07: implemented.**
- `README.md`: feature list, a Debugging section (what the host must do, a plain `lua` host snippet, the Teal
  configuration's fields, start order, the emmylua_dap download and its folder, offline placement, breakpoint
  moving, limits) and a Licenses section.
- `plugin.xml` `<description>`: a debugging paragraph. `LICENSE`: emmylua_dap as fetched, not shipped (and the
  vendored `tl`, which was missing).
- Text checked against ticket 04's and 09's CLion runs and the code (`EmmyLuaDap`, `TealDebugSettingsEditor`). The
  plain `lua` host snippet is not tried: no such host has been run yet.
