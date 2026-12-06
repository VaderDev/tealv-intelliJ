THROWAWAY - probes for [breakpoints in `.tl` files](../../issues/01-breakpoints-in-tl-files.md), feeding the
[CLion probe](../../issues/02-probe-dap-breakpoints-in-clion.md). Not production code.

- `line_drift.lua <tl.lua dir> <file.tl>...` - generates Lua the way `tl.loader()` does and flags any Lua line that
  shares no identifier with the same `.tl` line (drift). Generated names alone don't count: nested record tables land
  on the `record` line, `x is T` becomes `type(x) == "T"`.
- `app/` - a tiny Teal program (`main.tl`, `src/game/util.tl`: record, enum, multi-line expression) and `launch.lua`,
  which loads emmy_core, listens on `127.0.0.1:9966`, waits for the debug adapter, then runs `main.tl` under
  `tl.loader()`. From `app/`: `lua launch.lua <folder with emmy_core> <repo>/third_party/tl`.

Findings (2026-12-06, Linux container, Lua 5.5.1 and LuaJIT, vendored tl 0.24.8):

- **No line drift.** Run over the server's sources, its Lua-level tests and `tl.tl` (15k lines): 17 files, 31.6k
  identifiers, one flagged line, a false positive (`tl.tl:12446`, a closing paren moved up one line). Lua line N is
  `.tl` line N.
- **`tl.loader()` names chunks after the `.tl` file.** `require("src.game.util")` -> `@./src/game/util.tl`, and
  `debug.getinfo` reports the right `.tl` line inside it.
- **`tl.lua` 0.24.8 doesn't load on plain Lua 5.1** (`table.move` missing; the server backfills it in
  `tl_select.tl`). A `tl.loader()` launcher on 5.1 needs the same backfill. LuaJIT is fine.
- **`app/` runs** on 5.5 and LuaJIT with a stubbed emmy_core, and type-checks clean.
- **Not run: emmy_core and emmylua_dap.** The release binaries (emmy_core 1.9.2, emmylua_dap 0.5.0) were downloaded,
  but the sandbox refused to load downloaded native code. What follows is read from their source:
  - emmy_core finds the Lua API in-process (`dlsym(RTLD_DEFAULT)`; on Windows the first loaded module exporting
    `lua_gettop`), so one binary serves 5.1 to 5.5 and LuaJIT. A `lua.exe` that can load C modules qualifies.
  - Breakpoint matching (`FuzzyMatchFileName`) compares from the end, ignores case, treats `/` and `\` alike, skips
    `./`, and trims the longest `ext` from both names first. `./src/game/util.tl` matches `D:\p\src\game\util.tl`.
  - emmylua_dap maps a chunk back to a file only by appending or keeping an `ext`, relative to its own cwd, then to
    each `sourcePaths` entry. `./src/game/util.tl` resolves when `".tl"` is in `ext` and `sourcePaths` holds the
    program's working directory. A compiled chunk such as `build/src/game/util.lua` resolves to the `.lua` file, never
    the `.tl`; that route needs `emmy.fixPath`.
  - emmylua_dap never starts the program: `ideConnectDebugger: true` connects to the program's `tcpListen` (program
    first), `false` listens for its `tcpConnect` (debug configuration first).
  - emmylua_dap rewrites the host `localhost` to `[::1]`; emmy_core binds the first address `localhost` resolves to.
    Where that is 127.0.0.1 the connection fails, so the probe uses `127.0.0.1` on both sides.
