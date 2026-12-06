Type: task
Status: ready-for-agent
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
