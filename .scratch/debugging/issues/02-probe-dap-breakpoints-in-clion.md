Type: prototype
Status: ready-for-human
Blocked by: 01

## Question

Does LSP4IJ's DAP client with emmylua_dap, mapped to `*.tl`, stop on a breakpoint in a `.tl` file in CLion (Windows,
Lua 5.4), with no plugin code? This is step 1 of [01's recommended route](01-breakpoints-in-tl-files.md); the runtime
half is checked in [runtime-probe](../prototypes/runtime-probe/README.md), the IDE half only shows in an IDE.

### Setup

1. **emmy_core**: IntelliJ-EmmyLua, EmmyLua2 and Luanalysis all pack it into their plugin at build time (EmmyLua2:
   1.9.2, `debugger/windows/x64`), so with one of them installed it is likely on disk already:
   `find "$APPDATA/JetBrains" "$LOCALAPPDATA/JetBrains" -iname 'emmy_core*'` (MSYS2). Use its folder, or unzip the
   dll from the jar it sits in. Otherwise `win32-x64.zip` from the
   [EmmyLuaDebugger releases](https://github.com/EmmyLua/EmmyLuaDebugger/releases) (1.9.2 on 2026-12-06); extract
   `emmy_core.dll` into a folder, say `D:\utility\emmy`.
2. **emmylua_dap**: no LSP4IJ release has the EmmyLua template (it is on `main` only, 2026-11-30; 0.30.2 lacks it).
   Extract `emmylua_dap.exe` from `emmylua_dap-win32-x64.zip` of the
   [emmylua_dap releases](https://github.com/EmmyLuaLs/emmylua_dap/releases).
3. **Run configuration**: Run | Edit Configurations | + | Debug Adapter Protocol.
   - Server tab: a new server, command = the path to `emmylua_dap.exe`.
   - Mappings tab: keep `*.lua`, add the file name pattern `*.tl`.
   - Configuration tab: working directory =
     `<repo>\.scratch\debugging\prototypes\runtime-probe\app`; launch JSON:

     ```json
     {
       "type": "emmylua_new",
       "request": "launch",
       "host": "127.0.0.1",
       "port": 9966,
       "sourcePaths": ["${workspaceFolder}"],
       "ext": [".tl", ".lua"],
       "ideConnectDebugger": true
     }
     ```

### Steps and what to note

1. Before step 3: click the gutter of `app\src\game\util.tl` line 21. Expected: refused (today's symptom).
2. After step 3: same click. Expected: a breakpoint. Also put one on `main.tl` line 6.
3. In a terminal, from `app\`: `lua launch.lua D:\utility\emmy <repo>\third_party\tl`. It prints
   `waiting for the debug adapter...` and blocks.
4. Debug the run configuration. Expected: stops at `util.tl:21`, the editor opens `util.tl` at that line, the frames
   show `util.tl` and `main.tl`, Variables show `c` (fields `name`, `hits`, `mood`) and `by`.
5. Step over until line 24 and note the lines visited (21 to 23 are one statement; Lua may stop on each). Resume.
   Expected: stops at `main.tl:6`.
6. While stopped, add a breakpoint on `util.tl` line 26, Resume until `i = 3`. Expected: stops there (a breakpoint
   set mid-session).

Report per step: what happened, plus anything odd (a frame opening a `.lua` or nothing, a wrong line, a
connection error). If step 4 fails, the adapter's log helps: emmylua_dap writes one (path in its startup output in
the Debug tool window's console).

### Then

- Works: decide between shipping a `debugAdapterServer` (no Mappings step, `.tl` in `ext` by default) and documenting
  the setup only; ADR 0001 amendment either way.
- Fails: the failing step decides where to look (gutter: LSP4IJ mapping; connect: host/port, firewall; no stop:
  emmy_core matching; wrong file: emmylua_dap `ext`/`sourcePaths`).

## Comments

**2026-12-06: target changed.** The user's case is a C++ host application (reference: `project/teal`, `hello
--debug`), not a plain `lua` program; in step 3, start `hello --debug` instead of `launch.lua`, and skip step 1 of
Setup (the host links emmy_core). Map `*.lua` too, to see both kinds in one session.

**2026-12-06: optional now.** The user chose to ship fetch-on-first-Debug ([spec](../spec.md)), and ticket 04's IDE
steps check the same things without any hand setup. This probe stays as the cheap way to learn, before tickets 03
and 04 are built, whether emmy_core stops on a `.tl` line at all; it costs one manual emmylua_dap download.
