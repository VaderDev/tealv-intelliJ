Type: task
Status: resolved
Blocked by: 03

## What

Register the Teal debug adapter and a "Teal" run configuration that connects it to a running host application. See
[spec.md](../spec.md); every decision there applies.

- `plugin.xml`: `<debugAdapterServer id="tealDebugAdapter" name="Teal" factoryClass=...>` and the
  `configurationType`.
- Factory: `isDebuggableFile` (`*.tl`, `*.lua`), `createServerInstaller()` (a `ServerInstallerBase` over ticket 03 with the
  pins table), `canRun` Debug only.
- Run configuration: `DAPRunConfigurationBase` subclass with its own options (host, port, source root) and editor;
  `getDebugAdapterServer()` -> `tealDebugAdapter`. Check early that the base class accepts options that are not
  LSP4IJ's own (`ServerTraceConfigurable`, `getServerTrace` read them); adjust the design if not.
- Descriptor: `startServer()` (emmylua_dap from the cache, stdio), `getDebugMode()` LAUNCH,
  `getServerReadyConfig`, `getDapParameters`, `isDebuggableFile`, `getFileType`.
- A connect failure reads as "start the host first" with host and port, not as a bare emmylua_dap error.
- `CONTEXT.md`: **debug adapter**, **emmy_core**, **host application**.

## Decisions (settled, don't re-open)

- Spec decisions; nothing new.

## Verify

Here (Linux container):
- DAP parameters from a configuration built in a test (host, port, source root, `ext`, `ideConnectDebugger`).
- `isDebuggableFile`: `foo.tl`, `foo.d.tl` (harmless) and `foo.lua` yes, `foo.txt` no.
- Installer against a local HTTP server (via ticket 03's test setup): first run downloads, second doesn't.
- Not here: emmylua_dap itself (the sandbox refuses to run downloaded native code) and the IDE.

User, in CLion on Windows, with the reference host (`project/teal`: `hello --debug`, or `--watch --debug`):
1. The gutter accepts breakpoints in `scripts/hello-teal.tl`, `scripts/shop/cart.tl`, and, with no Lua plugin
   enabled, in `scripts/hello-lua.lua` and `scripts/shop/pricing.lua`.
2. Start `hello --debug` (it prints "Waiting for the EmmyLua debugger..."); Debug the "Teal" configuration: the first
   time, the download console, then the session.
3. Stops on the `.tl` and `.lua` breakpoints; frames open the right files at the right lines, across the Teal/Lua
   module boundary in `hello-shop`; Variables show locals and upvalues.
4. Step over / into / out across files; a breakpoint added while stopped is hit; Resume runs on.
5. Stop: `hello` behaves as with VS Code's detach; a second Debug against a new `hello --debug` needs no download.
6. Debug with `hello` not running: the message names host and port.
7. With the EmmyLua plugin enabled: `.lua` breakpoints are EmmyLua's in the gutter and still hit in the Teal
   session (LSP4IJ 0.30.2+); EmmyLua's own debugger still works on its own.
8. `--watch` reload: breakpoints in an edited and reloaded `.tl` module still hit.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean.
- Existing `TealServerTest` cases unchanged unless justified in Comments.

## Comments

**2026-12-06: implemented; waiting for the IDE check (User steps above).**
- `debug/EmmyLuaDap.kt`: the pins (emmylua_dap 0.5.0, six builds, SHA-256), cache folder per build
  (`emmylua_dap-0.5.0-win32-x64`), `installedExecutable()` (downloaded or placed by hand), `install()` over
  `ToolCache`.
- `debug/TealDebugAdapterFactory.kt`: `isDebuggable` (`.tl`, `.lua`), Debug only, no file-context configuration
  (`prepareConfiguration` false: the program is the host), installer (`DebugAdapterServerInstallerBase`: check =
  executable present, install = fetch).
- `debug/TealDebugAdapterDescriptor.kt`: starts emmylua_dap over stdio in the source root; launch parameters as the
  spec says (`sourcePaths` always sent: emmylua_dap rejects a launch without it); a missing executable resets the
  installer, so the next Debug downloads again; a `DAPClient` subclass prefixes any failed session start with
  "Could not attach to the host application at host:port. Start it first...", which LSP4IJ prints in the console.
  A generic LSP4IJ DAP configuration naming this adapter gets the default endpoint.
- `debug/TealDebugConfiguration.kt`: "Teal" configuration type (`TealDebug`), `DAPRunConfigurationBase` subclass
  with `TealDebugOptions` (extends LSP4IJ's options base: server trace kept), check for port range and source root;
  `debug/TealDebugSettingsEditor.kt`: host, port, source root.
- `plugin.xml`: `configurationType`, `debugAdapterServer`. `CONTEXT.md`: **host application**, **emmy_core**,
  **debug adapter**.
- Verified here: `TealDebugAdapterTest` (7: launch parameters, debuggable names, option defaults and trimming, pins
  per platform, unsupported platform, hand-placed executable). `./gradlew test buildPlugin` passes, 115 tests, none
  skipped. Compiles against LSP4IJ 0.21.0 without warnings.
- **Not verified:** anything in a running IDE (registration, gutter, the installer's console, the editor, emmylua_dap
  itself: the sandbox has no IDE and refuses downloaded native code); `verifyPlugin` not run. No test drives the
  installer end to end: the pinned hashes match only the real GitHub assets, and `ToolCacheTest` covers the fetch.
- emmylua_dap logs to `%LOCALAPPDATA%\emmylua_dap\logs` (`~/.local/share/emmylua_dap/logs` elsewhere), useful when
  a step fails.

**2026-12-06: works in CLion** (user, Windows, against the reference host). Reported as a whole, not step by step:
which of steps 5 to 8 (detach, host not running, EmmyLua plugin enabled, `--watch` reload) were tried is not known.

**2026-12-06: edge cases tried by the user** (CLion, Windows, reference host). Numbers from the session's list:
1. Host not running: the message appears but reads badly, wrapped twice
   (`java.util.concurrent.ExecutionException: com.intellij.execution.ExecutionException: Could not attach ...
   emmylua_dap: Failed to connect to debugger: IO Error: No connection could be made because the target machine
   actively refused it. (os error 10061)`), then LSP4IJ's "Disconnected successfully from the debug server." ->
   ticket 07.
2. Stop, then Debug again against the same running `hello --watch --debug`: seems to work.
3. Stop: `hello` carries on. Works.
4. `hello --debug` without `--watch`: the session ends cleanly.
5. `hello` killed while stopped at a breakpoint: the session stays, each step prints
   `Cannot step over: IO Error: An existing connection was forcibly closed by the remote host. (os error 10054)`.
   Acceptable for now (user) -> ticket 07.
6. Port mismatch (`--debug=3002`, configuration 9966): the message; fixing the port works.
7. Not tried (host address, `localhost`).
8. `.lua` breakpoints with EmmyLua2 enabled: hit in the Teal session.
9. EmmyLua2 disabled: `.lua` breakpoints and debugging work, but `.lua` files lose their language support (no
   parsing) -> the Lua-support question in the map.
10. Gutter in `.lua`: EmmyLua's line breakpoint with EmmyLua2 enabled, a DAP breakpoint without. Fine.
11. Breakpoint added while running: works.
12. Breakpoint removed mid-session: works.
13. **Blank line inside a function: never hit. Must be fixed (user)** -> ticket 08.
14. Multi-line statement: breakpoints on any of its lines hit; stepping visits each line plus once for the whole
    statement. Good.

Not tried yet (same list): 15 same file name in two folders, 16 `foo.tl` beside `foo.lua`, 17 `.d.tl`, 18 conditional
and hit-count breakpoints, 19 stepping across the Teal/Lua boundary, 20 Evaluate/Watch in `.tl`, 21 Variables
(records, enums, upvalues, globals), 22 frames through sol2/C++ and `@tl.lua`, 23 Pause while `--watch` idles,
24 runtime error in `.tl`, 25-26 `--watch` reload (edit, type error), 27-29 emmylua_dap deleted / first download /
offline, 30 spaces or non-ASCII in paths, 31 relative chunk names (`hello --debug scripts`) and source root,
32 invalid source root or port, 33 two hosts at once, 34 Run button disabled, 35 EmmyLua's own debugger still works,
36 Teal language features unaffected during a session.
