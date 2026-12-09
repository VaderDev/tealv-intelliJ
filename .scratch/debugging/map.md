Label: wayfinder:map
Status: building (attach mode works in CLion, 2026-12-06)

## Destination

Stopping on a line of a `.tl` file in the debugger, the way `.lua` files already work, without IntelliJ-native
debugger code (ADR 0001). Either a documented setup the user follows, or a thin registration shipped by the
companion plugin.

## Notes

- Glossary in [CONTEXT.md](../../CONTEXT.md) (**companion plugin**, **LSP4IJ**, **TextMate route**). Architecture in
  [ADR 0001](../../docs/adr/0001-lsp-client-architecture-for-teal-plugin.md).
- Symptom (user report): the gutter accepts breakpoints in `.lua`, refuses them in `.tl`; IntelliJ or CLion with a Lua
  debugger plugin (EmmyLua, EmmyLua2 or Luanalysis).
- `.tl` has no `FileType`/`Language` of its own here: TextMate bundle plus LSP4IJ `fileNamePatternMapping`.
- The sandbox now has `lua` (5.1 to 5.5, LuaJIT) and the vendored `tl`, so the `tl` side is run, not just read. It
  still has no IDE, and it refuses to load downloaded native code (emmy_core, emmylua_dap): those parts stay read.

## Decisions so far

- [Breakpoints in .tl files](issues/01-breakpoints-in-tl-files.md): the Lua plugins' breakpoint types accept only
  their own Lua file type, and the platform hands breakpoints to a debug process by exact type class, so neither a
  breakpoint type of our own nor an upstream EmmyLua change is a good route. The runtime already cooperates. tl names
  chunks after the `.tl` file (`tl.loader()`, `tl run`) and keeps lines in place. emmy_core matches breakpoints by
  path suffix and line, whatever the file type. Recommended: LSP4IJ's DAP client with emmylua_dap, mapped to `*.tl`
  and with `".tl"` in `ext`. Probe it as a plain run configuration first, then maybe ship it as a `debugAdapterServer`
  registration.

- [Runtime probe](prototypes/runtime-probe/README.md) (2026-12-06, run): no line drift between `tl.loader()` output
  and the `.tl` source over 31.6k identifiers (`tl.tl` plus the server); chunks are named `@./src/game/util.tl`.
  Read in source: emmylua_dap rewrites `localhost` to `[::1]`, so use `127.0.0.1` on both sides; compiled chunks
  (`build/...lua`) open the `.lua` in frames unless `emmy.fixPath` remaps them.

- [Spec](spec.md) (2026-12-06, user's choice): attach mode for embedding hosts first. The user's code runs in a C++
  host (reference: the `teal` repo, `hello --debug`) that links emmy_core 1.9.2, compiles `.tl` with the `tl` library
  at load time (chunks named after the `.tl` path) and listens on `127.0.0.1:9966`; VS Code already debugs it. The
  plugin registers `tealDebugAdapter` (claims `.tl` and `.lua`) and a "Teal" run configuration (host, port, source
  root), and fetches emmylua_dap 0.5.0 on first Debug (pinned, SHA-256, IDE system folder). A Lua plugin's native
  `.lua` breakpoints are forwarded by LSP4IJ 0.30.2+. ADR 0001 fifth amendment. The hand-made
  [CLion probe](issues/02-probe-dap-breakpoints-in-clion.md) stays optional.
- Teal-only debugging (plain `lua` + `tl.loader()`, the plugin providing emmy_core and a launcher) is deferred, next
  after attach mode. Worked out before the user's clarification: launcher in Teal shipped with the server scripts,
  emmy_core picked by the interpreter binary's architecture, one composite `ProcessHandler` (adapter stdout = DAP
  pipe), ready line before the adapter connects. emmy_core 1.9.2 pins: win32-x64.zip `c7e70b20...`, win32-x86.zip
  `74267fcc...`, darwin-arm64.zip `d025c40a...`, darwin-x64.zip `34e70fc6...`, linux-x64.zip `275efd6a...`; its repo has
  no license file, so fetch, don't bundle. Pure-Lua debugger kept as a possible later addition.
- [Breakpoints on lines without code](issues/08-breakpoints-on-lines-without-code.md) (2026-12-06, grilled): nothing
  downstream moves a line (emmylua_dap, emmy_core match exactly), so the plugin does. The Teal server tells, from
  tl's AST, where each breakpoint of a `.tl` or `.lua` file runs (next line in the block, else the block's last;
  `else` into its branch, block `end` past the statement, `local function` header into the body, a line above a
  definition to its `end`); grey with a reason where nothing fits (type declarations, empty blocks, collisions).
  `HostClient` rewrites `setBreakpoints` on the wire; LSP4IJ 0.30.2 matches stops to the moved line. Line events
  measured in the [line-events probe](prototypes/line-events/README.md). Built in
  [09](issues/09-move-breakpoints-to-lines-that-run.md): `breakpoints.tl`, `BreakpointMover`; a record used as a value
  emits code on its header line, so type declarations are grey only when tl elides them. Checked in CLion.

- [Retry the attach](issues/10-retry-the-attach.md) with [07](issues/07-attach-error-messages.md) (2026-12-07): a
  refused `launch` is retried for the configuration's "Wait for the host" (10 s), which supersedes 06's socket-table
  polling; failures print one plain message by kind; a host killed mid-session ends the session (emmylua_dap sends no
  `terminated` on a read error). Not yet tried in CLion. 2026-12-09: the wait moved to Settings | Teal with a
  per-configuration override, and may be "until stopped".

## Not yet specified

- Compiled output (`tl gen` / `cyan build` + plain `lua`): needs `emmy.fixPath` or running from the build folder;
  untested.
- Teal-only debugging, see above: needs its own spec when its turn comes.
- Hosts that `tcpConnect` to the IDE instead of listening (`ideConnectDebugger: false`).
- **Lua support without a Lua plugin** (user, 2026-12-06: "could this plugin just work for lua too? Do we even need
  another lua plugin?"). Debugging `.lua` already needs none. Editing does: without EmmyLua2, `.lua` loses parsing
  (ticket 04, item 9). Options, not decided:
  - A. Leave `.lua` editing to a Lua plugin (EmmyLua2, itself LSP4IJ + emmylua_ls). No work; breakpoints already
    reach a Teal session through LSP4IJ 0.30.2+ forwarding.
  - B. Fetch emmylua_ls (EmmyLuaLs, same org and release shape as emmylua_dap) with `ToolCache` and register it for
    `*.lua` through LSP4IJ, plus a Lua TextMate grammar. Full plain-Lua intelligence; clashes with EmmyLua2 when both
    are installed (two servers, two file types), so it needs an off switch or detection.
  - C. The Teal server checks `.lua` too (tl's lax mode). Knows the `.d.tl` declarations beside a `.lua` module,
    weak for plain Lua (no annotations, many `unknown`s).
  Leaning A now, B as a feature of its own; C only if `.d.tl`-aware Lua turns out to matter for the host's code.

## Out of scope

- A Teal `XDebugProcess` of our own, and any breakpoint type delegating to EmmyLua internals (see the ticket).
