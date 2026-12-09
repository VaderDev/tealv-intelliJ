# Spec: debugging `.tl` files in a host application

Status: ready for a build session.
Glossary in [CONTEXT.md](../../CONTEXT.md) (**companion plugin**, **LSP4IJ**); new terms **debug adapter**,
**emmy_core**, **host application** land there with ticket 04. Decision recorded in the fifth amendment to
[ADR 0001](../../docs/adr/0001-lsp-client-architecture-for-teal-plugin.md). Background: [map](map.md),
[research](issues/01-breakpoints-in-tl-files.md), [runtime probe](prototypes/runtime-probe/README.md).

## Problem

The user's `.tl` code runs inside a C++ **host application**; the reference is `hello` in the user's `teal` repo
(`project/teal`, `src/main.cpp`, `src/teal/runtime.cpp`, `src/emmy/debugger.cpp`). It embeds Lua 5.4 (sol2), links
emmy_core 1.9.2 built from source, and with `--debug[=[host:]port]` calls `tcpListen("127.0.0.1", 9966)` and waits
for the IDE. Its own package.path searcher type-checks and compiles `.tl` modules with the `tl` library at load
time (default generate options, lines preserved) and loads them as chunk `"@" .. path`, the path found along
`package.path`; `.lua` modules (`hello-lua.lua`, `shop/pricing.lua` beside `.d.tl` declarations) load as usual.
The script dir is absolute by default (`HELLO_SCRIPT_DIR`), so chunk names are absolute paths.

VS Code debugs `.lua` and `.tl` alike in it already (`.vscode/launch.json`: `emmylua_new`, `127.0.0.1:9966`,
`ideConnectDebugger: true`). In CLion the EmmyLua plugin debugs the `.lua` files, but the gutter refuses breakpoints
in `.tl` files: the Lua plugins accept only their own Lua file type, and the platform routes breakpoints by exact
type class. The user wants this independent of the EmmyLua plugins where possible.

## Goal

Start the host application, then Debug a "Teal" run configuration in CLion (or any IntelliJ IDE). It connects to the
host and stops on breakpoints in `.tl` and `.lua` files, with frames, variables and stepping across both, as VS Code
does. The first time, the plugin fetches the debug adapter by itself. No EmmyLua plugin needed, none in the way.

## Decisions (settled, don't re-open)

- **Route: LSP4IJ's DAP client + emmylua_dap, connecting to emmy_core in the host.** The plugin registers a
  `debugAdapterServer` (`tealDebugAdapter`); all debugger UI is LSP4IJ's. No `XDebugProcess`, no EmmyLua internals.
- **emmy_core is the host's business.** The plugin neither fetches nor loads it, and doesn't start the host. Its
  version must speak the protocol emmylua_dap 0.5.0 speaks; the IDE check in ticket 04 confirms it for the user's host.
- **`.tl` and `.lua` are debuggable**, through `isDebuggableFile` on the factory and the descriptor (name ends in
  `.tl` or `.lua`), not a `fileNamePatternMapping`: LSP4IJ logs a warning for a mapping whose id is no language
  server. `canPutAt` checks the name only, so the TextMate file type doesn't matter. Hosts mix both; a session
  blind to one of them is a regression from VS Code.
  - Without a Lua plugin, `.lua` gets LSP4IJ's DAP breakpoint like `.tl`.
  - With one (EmmyLua...), the gutter may create its native breakpoint in `.lua`. LSP4IJ 0.30.2+ forwards native
    line breakpoints in files the descriptor claims (`isDebuggableLineBreakpoint`, defaults to `isDebuggableFile`)
    into the running DAP session, keeping their type for the Lua plugin's own sessions. On older LSP4IJ they
    don't reach a Teal session; README says so. Nothing to call from our side, so the 0.21.0 API pin holds.
- **emmylua_dap is fetched on first Debug, not bundled** (MIT, but 3 MB per platform for six). The fetch runs in
  LSP4IJ's installer hook (`createServerInstaller()` -> a `ServerInstallerBase` with `checkServerInstalled` /
  `install`), which `DAPDebugRunner` runs before every session with its own "Downloading debugger" console.
- **Pinned version, SHA-256 checked, fixed URL.** No GitHub API call (no rate limit, no surprise upgrade); a bump is
  a code change with new hashes. Through the IDE's `HttpRequests` (proxy settings). Chosen by the IDE's OS and CPU.
  `https://github.com/EmmyLuaLs/emmylua_dap/releases/download/0.5.0/emmylua_dap-<asset>`, each holding
  `emmylua_dap[.exe]` at its root (2026-12-06):

  | Asset | SHA-256 |
  |---|---|
  | `win32-x64.zip` | `8605fbdf1ed91ded52a829bd284ea677d9e6f3610ee22e87e242e2b674d5b16d` |
  | `win32-arm64.zip` | `e55286623d40a90a72409c845be96cadfe4bf0fa5618e14e8f0b3e8b1f0d1742` |
  | `darwin-arm64.tar.gz` | `d2c53a4cd9afaa36fa2fe2e967936fd60970726af8ce617e860be738b3477f5b` |
  | `darwin-x64.tar.gz` | `1f48508a6af9edce493d92162e61ccfb100c8a6c6bdcc6e327ea9db319cd6758` |
  | `linux-x64-glibc.2.17.tar.gz` | `3b5e7a7cb92abcd8194329499a9068c7bf1395b31fe821e30505c122c79b9848` |
  | `linux-aarch64-glibc.2.17.tar.gz` | `a1a898d062090d5b210eff0e7707344ebc3a9af750bcf58781fe005cc1dc3d11` |

- **Cache: `<IDE system dir>/teal/emmylua_dap-0.5.0-<platform>/`**, written to a temp folder and renamed into place,
  so a half-finished download is never "installed". Not the plugin folder (gone on update), not `~/.lsp4ij`
  (LSP4IJ's). A failed fetch names the URL and that folder, so an offline user can place the file by hand.
- **Entry point: an own run configuration type, "Teal"**, a `DAPRunConfigurationBase` subclass bound to
  `tealDebugAdapter`, Debug only. Fields: **host**, **port** (9966), **source root** (default: project root). Not
  LSP4IJ's `DAPAttachRunConfiguration`: its "attach" means connecting the IDE to a running *debug adapter*, here the
  adapter is started and *it* connects to the host.
- **A session** (descriptor): `getDebugMode()` LAUNCH, so LSP4IJ calls `startServer()`, which starts emmylua_dap over
  stdio; `getServerReadyConfig` a short fixed timeout (0.21.0's default is 0 ms); `getDapParameters`:
  `type: emmylua_new`, `request: launch`, host, port, `sourcePaths: [source root]`, `ext: [".tl", ".lua"]`,
  `ideConnectDebugger: true`.
- **Host address: default `127.0.0.1`.** emmylua_dap parses the host as an IP literal, rewriting `localhost` to
  `[::1]`; emmy_core binds the first address its own host string resolves to. So the field takes what the host's
  `tcpListen` binds: `127.0.0.1` for `"127.0.0.1"`/`"0.0.0.0"` (the reference host avoids `localhost` for this
  reason), `localhost` (-> `[::1]`) for a host bound to IPv6.
- **Order: the host first.** emmylua_dap makes one connect attempt (5 s timeout). A failure ends the session with a
  message naming host and port and saying to start the host first. Never a test connection: emmy_core would take it
  for the IDE (the reference repo's VS Code task reads the socket table for the same reason).
  Amended 2026-12-07 (ticket 10): a refused attach is retried for the configuration's "Wait for the host" (10 s by
  default), so a CLion compound configuration can start host and debugger together; ticket 06 is superseded.
  Amended 2026-12-09: the wait is an IDE setting (Settings | Teal), a configuration may override it, and either may
  wait until stopped.
- **Source mapping.** A host names a chunk after the path it loaded (`@D:/.../scripts/hello-teal.tl` in the
  reference host, `@./scripts/foo.tl` under a plain `tl.loader()` with a relative `package.path`). Breakpoints match
  by path suffix whatever the root; frames take an absolute name as is and resolve a relative one against the source
  root, which must then be the folder the host's `package.path` entries are relative to.
- **LSP4IJ API surface: 0.21.0's** (the pinned version), which 0.30.2 keeps; avoid what 0.30.0 deprecated. The DAP API
  is `@ApiStatus.Experimental`: expect churn.
- **Hover asks the Teal server what to evaluate** (`teal/evaluatableExpression`, through `TealVariableSupport`, the
  descriptor's `DebugAdapterVariableSupport`). LSP4IJ's own pick is the word under the mouse: `"north"` evaluated the
  global `north` (`{nil} nil`), `1.5` over its `1` just `1`. The server answers from tokens: a whole literal as
  written, or the name chain up to the name; nothing over operators, keywords, comments. Type names
  (`local d: Direction`) still evaluate as globals.
- **Values show their type in the platform's `{type}` slot**, for every type: `{integer} 62`, `{number} 432.0`,
  `{table} table(0x0x29113c0, size = 3)`. `integer` for a number printed without fraction or exponent. A postfix (`62: integer`) or any
  other form would go into the value text, so Copy Value and inline values would carry it; rejected. A table keeps
  emmy_core's text, address and all (user, 2026-12-09: the address tells tables apart); its doubled "0x" comes
  from the C++ runtime printing its own. A
  contents preview (`{10, 20, 30}`) would take an extra `variables` round trip per table on every stop, not done.
- **Out of scope (later, maybe):** launching a plain `lua` program with an emmy_core the plugin provides ("Teal-only
  debugging", the earlier design, see the map; next after this spec); precompiled `.lua` output mapped back to
  `.tl` (`emmy.fixPath`); the reverse direction (adapter listens, host `tcpConnect`s); a setting pointing at an own
  emmylua_dap.

## Issues

1. [01: Breakpoints in .tl files](issues/01-breakpoints-in-tl-files.md) (research, resolved)
2. [02: Probe DAP breakpoints in CLion](issues/02-probe-dap-breakpoints-in-clion.md) (optional, see its Comments)
3. [03: Pinned tool downloads](issues/03-pinned-tool-downloads.md)
4. [04: Teal debug configuration](issues/04-teal-debug-adapter.md) (blocked by 03)
5. [05: Document debugging](issues/05-document-debugging.md) (blocked by 04)
6. [06: Wait for the host's port](issues/06-wait-for-host-port.md) (wontfix, superseded by 10)
7. [07: Attach error messages](issues/07-attach-error-messages.md) (resolved)
8. [08: Breakpoints on lines without code](issues/08-breakpoints-on-lines-without-code.md) (grilling, needs a decision)
9. [09: Move breakpoints to lines that run](issues/09-move-breakpoints-to-lines-that-run.md) (resolved)
10. [10: Retry the attach](issues/10-retry-the-attach.md) (resolved)
