Type: research
Status: resolved

## Question

Breakpoints work in `.lua` files, but the gutter refuses them in `.tl` files (IntelliJ or CLion, with a Lua
debugger plugin: EmmyLua, EmmyLua2 or Luanalysis). Why, and what is the cheapest route to stopping on a line of a
`.tl` file?

- Which debuggers matter, and what does their line breakpoint type check?
- Can a third-party plugin register an `XLineBreakpointType` that the Lua debug process actually honors? How does a
  debug process pick the breakpoint types it handles?
- Under `tl.loader()` and `tl run`, does the chunk name point at the `.tl` file, and do the lines match?
- Options on the table: (1) EmmyLua accepts `.tl` upstream, (2) this plugin registers a breakpoint type delegating to
  EmmyLua internals, (3) this plugin ships a Teal debug process. Which one, at what effort and risk, and how does it
  square with ADR 0001 (no IntelliJ-native language code beyond the thin shell)?

## Answer

**2026-12-06.** Source read on GitHub (default branches on that date, plus the tags named), nothing run: this sandbox
has no IDE, `lua` or `tl`. **Verified** below means "read in the source", never "seen working"; **inferred** means
reasoned from that source.

### Why the gutter refuses `.tl`

- **Verified.** This plugin registers no `FileType` or `Language`: `.tl` reaches the IDE through the TextMate bundle
  (`textmate.bundleProvider`) plus LSP4IJ's `fileNamePatternMapping patterns="*.tl"` (`plugin.xml`). So a `.tl`
  file's `fileType` is TextMate's.
- **Verified.** All three Lua plugins accept a line breakpoint only in their own Lua file type:
  - IntelliJ-EmmyLua: `LuaLineBreakpointType.canPutAt` is `file.fileType === LuaFileType.INSTANCE`
    ([LuaLineBreakpointType.kt](https://github.com/EmmyLua/IntelliJ-EmmyLua/blob/master/src/main/java/com/tang/intellij/lua/debugger/LuaLineBreakpointType.kt)).
  - Luanalysis (EmmyLua fork): same check
    ([LuaLineBreakpointType.kt](https://github.com/Benjamin-Dobell/IntelliJ-Luanalysis/blob/master/src/main/java/com/tang/intellij/lua/debugger/LuaLineBreakpointType.kt)).
  - Intellij-EmmyLua2 (built on LSP4IJ, since-build 251): the same file type check, then Lua PSI checks on the line
    ([LuaLineBreakpointType.kt](https://github.com/EmmyLua/Intellij-EmmyLua2/blob/main/src/main/java/com/tang/intellij/lua/debugger/LuaLineBreakpointType.kt)).

  No breakpoint type accepts the file, so the gutter offers nothing. The user's first hypothesis holds.

### Can another plugin's breakpoint type reach the Lua debug process? No

- **Verified.** The platform routes breakpoints to a debug process by exact type class: `XDebugSessionImpl`
  asks `getBreakpointHandlers()`, fetches `getBreakpoints(handler.getBreakpointTypeClass())`, and on a change
  matches `handler.getBreakpointTypeClass().equals(type.getClass())`
  ([XDebugSessionImpl.java, branch 242](https://github.com/JetBrains/intellij-community/blob/242/platform/xdebugger-impl/src/com/intellij/xdebugger/impl/XDebugSessionImpl.java)).
- **Verified.** EmmyLua's `LuaDebugProcess` (base of the Emmy and MobDebug processes) has one handler, for
  `LuaLineBreakpointType::class.java`. `EmmyDebugProcessBase.sendInitReq` sends only
  `getBreakpoints(LuaLineBreakpointType::class.java)`
  ([LuaDebugProcess.kt](https://github.com/EmmyLua/IntelliJ-EmmyLua/blob/master/src/main/java/com/tang/intellij/lua/debugger/LuaDebugProcess.kt),
  [EmmyDebugProcessBase.kt](https://github.com/EmmyLua/IntelliJ-EmmyLua/blob/master/src/main/java/com/tang/intellij/lua/debugger/emmy/EmmyDebugProcessBase.kt)).
  `LuaLineBreakpointType` is a final Kotlin class, so subclassing it is not an option either.
- **Verified, and notable.** EmmyLua2's `DebugBreakpointManager.getAllLuaBreakpoints` takes breakpoints whose type is
  `LuaLineBreakpointType` **or LSP4IJ's `DAPBreakpointType`**. Its session start (`initializeBreakpoints`) sends both
  kinds, but the runtime handler is still only for `LuaLineBreakpointType`
  ([DebugBreakpointManager.kt](https://github.com/EmmyLua/Intellij-EmmyLua2/blob/main/src/main/java/com/tang/intellij/lua/debugger/breakpoint/DebugBreakpointManager.kt)).
  **Inferred:** with EmmyLua2's own Emmy run configuration, a DAP breakpoint in a `.tl` file set *before* the session
  starts reaches emmy_core; one added mid-session does not.
- The only way to make classic EmmyLua honor our breakpoints is option (2) taken further. Catch the session, cast the
  process to `com.tang...EmmyDebugProcessBase` and call its public `send(AddBreakPointReq(...))`. That depends on
  another plugin's internals, which exist in three diverging forks under one package name. A hit also comes back as
  `positionReached`, not `breakpointReached`, because `getBreakpoint` only searches `LuaLineBreakpointType`.
  **Rejected.**

### The runtime half already works

- **Verified, emmy_core** ([emmy_debugger.cpp](https://github.com/EmmyLua/EmmyLuaDebugger/blob/master/emmy_debugger/src/debugger/emmy_debugger.cpp)):
  `FindBreakPoint` matches on line equality plus `FuzzyMatchFileName(chunkname, bp->file)`. That compares from the end,
  ignores case, tolerates `./`, and first trims the longest extension from the `ext` list the client sent in
  `InitReq`. It has no notion of file type, so `./src/foo.tl` matches a breakpoint on `/proj/src/foo.tl`. `GetFile`
  strips the `@` and passes the name through an optional Lua hook `emmy.fixPath(path)`, which can remap chunk names
  (e.g. `build/foo.lua` -> `src/foo.tl`).
- **Verified, tl 0.24.8** ([tl.lua](https://github.com/teal-language/tl/blob/v0.24.8/tl.lua),
  [tl CLI](https://github.com/teal-language/tl/blob/v0.24.8/tl)):
  - `tl.loader()` -> `tl_package_loader` -> `load(code, "@" .. found_filename, "t")`. `found_filename` comes from
    `search_for`, which is `package.path` (or `TL_PATH`) with `.lua` swapped for `.tl`, so a typical name is
    `@./src/foo.tl`.
  - `tl run script.tl` -> `type_check_and_load` -> `load(tl.generate(...), "@" .. filename)`, with the name as typed.
    It also calls `tl.loader()`, so required modules get `.tl` names too.
- **Verified in code, inferred in effect:** both paths generate with `preserve_newlines = true`
  (`fast_generate_opts` / `default_generate_opts`). `tl gen` uses the same options. The generator pads output with
  `\n` until each node sits on its source line (`add_child`: `if child.y > out.y + out.h ... ("\n"):rep(delta)`). It
  only ever adds lines. Compat preambles go on line 1. So Lua line N is `.tl` line N, unless some construct generates
  more lines than it spans, which would make later lines drift until the next resync. I found no such construct, but
  did not test.

### LSP4IJ already has a breakpoint type for any file pattern

- **Verified.** LSP4IJ (already this plugin's dependency) has a DAP client. Its `DAPBreakpointType.canPutAt` ->
  `DebugAdapterManager.isDebuggableFile`. That is true when a DAP server definition, or an existing DAP run
  configuration, maps the file through its **Mappings** (language, file type, or **file name pattern**, which "works
  in every IDE")
  ([DAPBreakpointTypeBase.java](https://github.com/redhat-developer/lsp4ij/blob/main/src/main/java/com/redhat/devtools/lsp4ij/dap/breakpoints/DAPBreakpointTypeBase.java),
  [DebugAdapterManager.java](https://github.com/redhat-developer/lsp4ij/blob/main/src/main/java/com/redhat/devtools/lsp4ij/dap/DebugAdapterManager.java),
  [DAP UserGuide, Mappings tab](https://github.com/redhat-developer/lsp4ij/blob/main/docs/dap/UserGuide.md)).
  The pinned `lsp4ijVersion` 0.21.0 already has DAP, the `debugAdapterServer` extension point and the same
  `canPutAt` ([plugin.xml at 0.21.0](https://github.com/redhat-developer/lsp4ij/blob/0.21.0/src/main/resources/META-INF/plugin.xml)).
- **Verified.** LSP4IJ 0.30.2 (2026-11-30) bundles an "EmmyLua Debug Adapter (Lua)" template, added 2026-11-28. It
  installs [emmylua_dap](https://github.com/EmmyLuaLs/emmylua_dap), maps `*.lua`, and launches `emmylua_new` with
  `"ext": [".lua", ".lua.txt", ".lua.bytes"]`
  ([template.json](https://github.com/redhat-developer/lsp4ij/blob/main/src/main/resources/templates/dap/emmylua-dap/template.json),
  [launch.json](https://github.com/redhat-developer/lsp4ij/blob/main/src/main/resources/templates/dap/emmylua-dap/launch.json),
  [emmylua-dap.md](https://github.com/redhat-developer/lsp4ij/blob/main/docs/dap/user-defined-dap/emmylua-dap.md)).
- **Verified.** emmylua_dap passes a `setBreakpoints` source path and line to emmy_core verbatim, and forwards the
  launch `ext` list in `InitReq`. Its stack frames find the file by trying the chunk name against each `ext`, then
  joining it with `sourcePaths`
  ([set_breakpoint_request.rs](https://github.com/EmmyLuaLs/emmylua_dap/blob/main/src/handler/set_breakpoint_request.rs),
  [launch_request.rs](https://github.com/EmmyLuaLs/emmylua_dap/blob/main/src/handler/launch_request.rs),
  [stack_trace_request.rs](https://github.com/EmmyLuaLs/emmylua_dap/blob/main/src/handler/stack_trace_request.rs)).
  **Inferred:** with the template's `ext`, a `foo.tl` frame resolves to no file, because `foo.tl` doesn't end in
  `.lua` and `foo.tl.lua` doesn't exist. Adding `".tl"` fixes that.

### Recommended route: LSP4IJ DAP + emmylua_dap, mapped to `*.tl`

Not the user's options (1) to (3). This gives stock LSP4IJ debugger UX, an external adapter, and at most a thin
registration in this plugin: the same shape ADR 0001 chose for language intelligence. No IntelliJ-native debugger
code, no coupling to EmmyLua's internals.

1. **Probe, no plugin code (minutes).**
   - Create a DAP run configuration from the EmmyLua template.
   - In Mappings, add the file name pattern `*.tl`.
   - In the launch JSON, set `"ext": [".tl", ".lua"]`.
   - Start the program through a Lua launcher, since Teal can't `require` an untyped native module without a
     declaration:

   ```lua
   package.cpath = package.cpath .. ";/path/to/emmy/?.dll"   -- .so / .dylib elsewhere
   local dbg = require("emmy_core")
   dbg.tcpListen("localhost", 9966)
   dbg.waitIDE()
   require("tl").loader()
   require("main")                                           -- main.tl
   ```

   Expected: the gutter takes `.tl` breakpoints, emmy_core stops on them, and frames open the `.tl` file. Every step
   is inferred from source; this probe is what verifies it.
2. **Ship it (about a day plus IDE testing), only if the probe works.**
   - Register a `debugAdapterServer` in `plugin.xml`, with a factory whose `isDebuggableFile` accepts `*.tl` (or a
     `fileNamePatternMapping` with the DAP server's id).
   - Add a default launch configuration carrying the `ext` above, and reuse emmylua_dap's installer.
   - It adds one small Kotlin factory and no Teal server change. It's still within ADR 0001's thin shell, but worth an
     amendment line, because "the plugin registers a debug adapter" is new scope.
3. **Compiled output instead of `tl.loader()`.** Run the `cyan build` / `tl gen` Lua and remap with `emmy.fixPath`
   (`build/foo.lua` -> `src/foo.tl`). Or rely on the `ext` trim: with `.tl` and `.lua` both listed, `foo.lua` next to
   `foo.tl` matches a `foo.tl` breakpoint. Both rest on line preservation.

### Rejected

- **(1) EmmyLua accepts `.tl` upstream.** `canPutAt` would have to accept a TextMate file type it can't parse, and
  EmmyLua2 also runs Lua PSI checks on the line. It's unlikely to be merged, and it's on someone else's timeline (the
  ADR's recurring objection). EmmyLua2 already takes DAP breakpoints at session start, so the DAP route gets that
  interop for free.
- **(2) A breakpoint type delegating to EmmyLua.** The platform's dispatch is by exact class, see above. Only the
  internals hack works, and it is fragile across three forks.
- **(3) A Teal debug process.** `XDebugProcess`, frames, values, evaluator and a wire protocol to emmy_core or
  mobdebug: weeks of IntelliJ-native code that LSP4IJ's DAP client already provides stock. Against ADR 0001.
- **User-side shortcut: add `*.tl` to EmmyLua's Lua file type.** `canPutAt` would pass, and EmmyLua would send `.tl`
  in `InitReq` (`LuaFileManager.extensions` reads the Lua associations). But `.tl` files would lose this plugin's
  TextMate highlighting and the TextMate-keyed spellchecker, and EmmyLua would flag Teal syntax as errors. Acceptable
  only as a throwaway probe.

### Risks and open questions

- Nothing above was run. The probe in step 1 is the verification.
- Which Lua plugin the user has doesn't matter for the DAP route. It does matter for the user-side shortcut and for
  EmmyLua2's session-start interop.
- Line drift in generated Lua: none expected (see above). Worth a probe on a file with records, enums and
  multi-line expressions.
- emmy_core is a native library loaded by the *user's program*, not by the Teal server, so the server's
  no-native-modules rule is untouched. emmy_core has state code for 5.1 to 5.5 and LuaJIT (`lua_state_*.cpp`), but
  release binaries per OS and Lua version weren't checked.
- emmylua_dap is young (template fallback 0.5.0). LSP4IJ's DAP API is still moving: its recent change notes deprecate
  several DAP methods. A shipped `debugAdapterServer` follows that churn.
- EmmyLua2's ext list for `InitReq` and its `.tl` frame resolution were not read.
- Runtime forwarding of native breakpoints to DAP sessions (LSP4IJ UserGuide, "Forwarding native line breakpoints")
  is newer than 0.21.0, and not needed here: `.tl` has no native breakpoint type.
