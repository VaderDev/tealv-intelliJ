# TODO

Where the work stands and what comes next. Updated at the end of every session turn; read this first.

Last updated: 2026-12-06 (module folders).

## Next step

**Windows checks in CLion** (user, with a plugin built from branch `windows-lua-only`).
Install: Settings | Plugins | gear | Install Plugin from Disk, pick
`.build-linux\build\distributions\teal-intellij-0.8.1.zip` (container build, no settings-search index)
or the `build\distributions` zip of a Windows `./gradlew buildPlugin`; restart CLion.

1. Settings | Languages & Frameworks | Teal: the status line shows the Lua and tl in use. Auto with the
   hererocks variables set shows the installed tl; "Bundled with the plugin" shows `(bundled)` and
   Apply restarts the server.
2. Remove `LUA_PATH_5_4`/`LUA_CPATH_5_4`, restart CLion, Auto: the server runs on the bundled tl.
   If it does, `D:\utility\lua54` and the extensionless `D:\utility\Lua\lua` link can go.
3. A bad interpreter path: a short notification with "Open Teal settings".
4. Find Usages and Go to Implementation across files (the `dir /s /b` workspace scan; the tests pass
   on Windows now, but the real IDE hasn't been tried).

CLion result 2026-12-06: most things work. Requires said "module not found" in the CMake sample
(`teal/scripts/`, no `tlconfig.lua`): decided tlconfig `include_dir` over an IDE setting. Done (uncommitted
in the sample, committed here): `teal/tlconfig.lua` with `include_dir = { "scripts" }`; the error now
names the folders searched and `include_dir`; Ctrl+click on a require and the quick fix's module names
follow `include_dir`/`source_dir` too. Re-checked in CLion: works.

Then merge `windows-lua-only` into `main` (fast-forward) once the user is happy with it.

## Then

1. **Release**: a "Bump version to 0.9.0" commit (`pluginVersion` + a `changeNotes` line, CLAUDE.md
   Releases). User-facing summary: runs with only a Lua interpreter (tl bundled, no LuaRocks), works
   on Windows, new Teal settings page (interpreter, tl library), Lua 5.1 to 5.5 and LuaJIT.
2. **tl version download** in Settings (agreed as the next feature): another `TlLibrary.Source`
   that yields a cached `tl.lua` path; versions from the repo's tags, file from
   `raw.githubusercontent.com/teal-language/tl/v<ver>/tl.lua` via the IDE's HTTP client (proxy),
   cached under the IDE system dir; offer only >= the bundled version.
3. **Breakpoints in `.tl`**: research done in `.scratch/debugging/` (recommended: LSP4IJ's DAP client
   with emmylua_dap mapped to `*.tl`). Next is the user-side probe described in its map; no plugin
   code before it works.

## Known gaps (decided to leave for now)

- macOS: a `tl` from `luarocks --local` (LUA_PATH only in shell rc files) is not seen when the IDE
  starts from the Dock; the server quietly uses the bundled tl. Workaround: the "tl.lua file" setting.
- Unexplained: `TealServerConnectionProviderTest` passed on Windows before the LSP line-ending fix
  although it reads the same framing. Look at it if anything framing-related comes back.
- Container: `buildSearchableOptions` needs fonts (`pacman -S ttf-dejavu`); until then the
  container's gradle-home sets `tealSearchableOptions=false`, so its zips miss the settings-search index.

## Working notes

- Linux builds in this container go to `.build-linux/` only:
  `GRADLE_USER_HOME=$PWD/.build-linux/gradle-home ./gradlew test buildPlugin`.
  Never write into the Windows build dirs (`build/`, `.gradle/`, `.intellijPlatform/`, `.kotlin/`).
- Server tests on other Lua versions: put a `lua` symlink to `lua5.1`/`lua5.2`/`lua5.3`/`luajit`
  first on PATH. All passed on 2026-12-06.
- The user runs Windows tests from MSYS2 (`./gradlew test`); Gradle prints full failure messages,
  and server test failures carry the server's stderr.

## Done

Committed on branch `windows-lua-only` (2026-12-06), all tests green on Linux and Windows:

- Lua discovery works on Windows (`lua.exe`, `lua54.exe`...), Settings | Languages & Frameworks | Teal
  (interpreter, tl library: Auto / Bundled / file), failures say what was searched.
- No LuaRocks anywhere: tl 0.24.8 vendored in `third_party/tl/`, build via `scripts/teal-build.lua`,
  server picks its tl in `tl_select.tl` (ADR 0002 amendment).
- Lua 5.1/5.2 without compat53: `table.move`/`utf8.char` backfill in `tl_select.tl` and the build script.
- Windows server fixes: LSP header line endings (`rpc.tl`), native paths everywhere (`paths.tl`).
- Gradle: Foojay JDK 17 resolver, Windows tool lookup (`PATHEXT`, `Path`), `tealBuildDir` hook,
  full test failure messages on the console.
- Tests: Windows URI helper, `LUA_PATH_5_x` override, fail-fast server tests with stderr,
  `paths_test.tl`.
- Research: breakpoints in `.tl` files (`.scratch/debugging/`).- Plugin renamed to "Teal V" (`plugin.xml` only; the id stays `com.spacylab.teal`, so it replaces an
  installed Teal). Language-facing labels (settings page, LSP server, notifications) stay "Teal".
- Container builds skip the settings-search index via `tealSearchableOptions=false`.
- Module folders: `Workspace.module_dirs` (include_dir, source_dir, root) feeds tl.path, the quick fix's
  module names and the not-found hint; require targets use `tl.search_module` (ticket 05's root-only,
  `.tl`-first rules superseded: `.d.tl` first like tl, rocks via package.path resolve too).
