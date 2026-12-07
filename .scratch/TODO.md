# TODO

Where the work stands and what comes next. Updated at the end of every session turn; read this first.

Last updated: 2026-12-07 (0.10.0 bump committed on `main`, not pushed; 0.9.1 was never uploaded, and `main` had
22 commits past its bump, so the first Marketplace release is 0.10.0. User ran the release checks: all work.
Queue below re-ranked with the user; typing indentation moved to the top after the release).

## Next step

**Release 0.10.0** (user), first Marketplace upload as a new plugin, id `com.vaderdev.teal`.

Release checks passed (user, 2026-12-07): ticket 06 rename with `cart.tl` open and closed, Lua discovery after
the `TealLuaRuntime` probe change, `./gradlew runClion`, `./gradlew test` on Windows.

Push `main`, then upload the zip from `./gradlew buildPlugin` on Windows (has the settings-search index).

## Then

Ranked 2026-12-07 (base functionality over extras, user 2026-12-06):

2. **Indentation while typing, from the server** (`textDocument/onTypeFormatting`), next (user, 2026-12-07):
   Enter follows the TextMate `indentationRules` today, which know neither +2 continuation nor hanging brackets, so typing and Reformat
   Code disagree; also dedent on typing `end`/`else`/`until`. Same route as doc-comments ticket 05 (skeleton on
   Enter after `---`, caret placement to prototype first).
3. **Debugger: retry the attach when it fails on start** (high priority, user 2026-12-07), together with
   **ticket 07** (readable attach errors). Today a "Teal" debug session whose first connect to the host's
   emmy_core fails (host still starting, port not open yet) just ends with the error. Retry for a few seconds
   before giving up; the console shows the attempts, cancel stops them. Safe under the spec's "no test
   connection" rule only while the failure is a refused connect (nothing listening, so emmy_core never saw it).
   Overlaps ticket 06 (wait for the host's port by polling the socket table): a retry may cover its
   compound-configuration case without the netstat parsing; settle which before building either. Final failure
   gets ticket 07's message. Needs a ticket in `.scratch/debugging/issues/`.
4. **Document symbols** (`textDocument/documentSymbol`): Structure view, breadcrumbs, File Structure
   popup (Ctrl+F12), all empty for `.tl` today. Records (nested), enums, interfaces, functions, methods,
   top-level locals; names and positions are in tl's type report / `symbols_by_file`.
5. **Project index**: one cached list of workspace `.tl` files plus each file's declarations, kept current
   by the `didChangeWatchedFiles` registration the server already has. Replaces the per-request `find`/`dir`
   walk in `requires.tl`; feeds workspace symbols, the quick fix and the scan's "files mentioning the name".
   Design first (what a declaration entry holds, cost of the first build on a big project).
6. **Workspace symbols** (`workspace/symbol`): Go to Symbol / Search Everywhere for `.tl`, from the index.
7. **Missing-require quick fix, extended** (offered 2026-12-07): today only `unknown type X` gets it.
   Also `unknown variable: Player` (a global record used as a value, `Player.new()`), `global function` and
   global variables (the scan finds only `global record|enum|interface|type`), qualified `unknown type shop.Player`.
8. **Folding and selection ranges** (`foldingRange`, `selectionRange`): `function`/`if`/`record` ... `end`
   folding, Ctrl+W extend selection. Check first what IntelliJ's TextMate support already folds.
9. **Inlay hints** (`textDocument/inlayHint`): inferred types on `local x = ...`, loop variables, lambda
   parameters; the type report has them.
10. **CI**: GitHub Actions on Linux, Windows, macOS with Lua 5.1, 5.4, LuaJIT (`./gradlew test buildPlugin`),
    so Windows and macOS behavior stops depending on manual runs. Remote: `VaderDev/teal-intellij-v`.

After those, roughly in order:

- **tl version download** in Settings: another `TlLibrary.Source` that yields a cached `tl.lua` path;
  versions from the repo's tags, file from `raw.githubusercontent.com/teal-language/tl/v<ver>/tl.lua` via the
  IDE's HTTP client (proxy), cached under the IDE system dir (`download/ToolCache`); offer only >= the bundled
  version.
- **Debugging, rest** (`.scratch/debugging/spec.md`, `map.md`): ticket 06 (wait for the host's port) if the
  retry doesn't cover compound configurations; then Teal-only debugging (plain `lua`, plugin-provided
  emmy_core).
- **Rename conflict check**: a new name may shadow or be shadowed.
- **Type hierarchy** (records `is` interfaces) and **call hierarchy**.
- **Doc comments ticket 06**: color `@param`/`@return`... via semantic tokens -> `DOC_COMMENT_TAG` (needs triage).
- **Formatting round 3** (user asked 2026-12-06; not specified, ranked by Claude's guess at value): line breaks
  past a right margin (breaks "never moves code between lines" on purpose; needs a width); blank lines (collapse
  runs, none at a block's start or end, final newline: LSP `insertFinalNewline`/`trimFinalNewlines`, if LSP4IJ
  sends them, unchecked); a Teal Code Style page (or `.editorconfig`/`tlconfig.lua` keys) for margin,
  continuation levels, brace padding, keyword spacing; comments (`--x` -> `-- x`, aligned trailing comments),
  spacing in `[ ]`, `not(x)`. Also floated: sorting requires, quote style.
- **Lua without a Lua plugin?** Open question, options A/B/C in `.scratch/debugging/map.md`. Leaning: keep
  EmmyLua2 for `.lua` editing for now.

## Known gaps (decided to leave for now)

- Highlight usages counts the first name of `a, b = 1, 2` as a read.
- Rename of a non-local scans on confirm (0.9 to 1.8 s in this repo, dominated by `third_party/tl/tl.tl`);
  the project index may help. Live rename: declined, stays the dialog.
- macOS: a `tl` from `luarocks --local` (LUA_PATH only in shell rc files) is not seen when the IDE
  starts from the Dock; the server quietly uses the bundled tl. Workaround: the "tl.lua file" setting.
- Unexplained: `TealServerConnectionProviderTest` passed on Windows before the LSP line-ending fix
  although it reads the same framing. Look at it if anything framing-related comes back.
- Container: `buildSearchableOptions` needs fontconfig and fonts (`pacman -S ttf-dejavu`; fails with "Fontconfig head is null"); until then the
  container's gradle-home sets `tealSearchableOptions=false`, so its zips miss the settings-search index.

## Working notes

- Linux builds in this container go to `.build-linux/` only:
  `GRADLE_USER_HOME=$PWD/.build-linux/gradle-home ./gradlew test buildPlugin`.
  Never write into the Windows build dirs (`build/`, `.gradle/`, `.intellijPlatform/`, `.kotlin/`).
- Server tests on other Lua versions: put a `lua` symlink to `lua5.1`/`lua5.2`/`lua5.3`/`luajit`
  first on PATH; `./gradlew test --rerun` (PATH is no task input, so a plain `test` stays up to date).
- Dev loop without IDE restarts: `./gradlew runIde` (IC) or `runClion` (CLion: `clionVersion`, or the install at
  `tealClionPath`), then `prepareSandbox` / `prepareSandbox_runClion` + refocus reloads the plugin (dynamic plugin,
  auto-reload).
- The user runs Windows tests from MSYS2 (`./gradlew test`); Gradle prints full failure messages,
  and server test failures carry the server's stderr.

## Done

In 0.10.0 (on `main`, not yet uploaded):

- **Debugging** `.tl` and `.lua` in embedding hosts, attach mode (`.scratch/debugging/`, ADR 0001 fifth
  amendment): tickets 03 (`download/ToolCache`), 04 (`debug/`: emmylua_dap adapter, installer, "Teal" run
  configuration), 05 (README Debugging section), 09 (breakpoints on lines that never run move, per
  `teal/breakpointLines`). Works in CLion and on Windows (user, 2026-12-06).
- **Reformat Code** (`format.tl`, `.scratch/formatting/`): rounds 1 and 2 (files with syntax errors per
  top-level statement, hanging brackets at +2, keyword spacing). User tested round 1; later rules taken as
  passed until reported.
- **Doc comments** stage 1 (`docs.tl`): hover and `completionItem/resolve` show the doc, Doxygen tags rendered.
- **Highlight usages and rename** (`.scratch/navigation` tickets 04/05; user checked both 2026-12-07).
  prepareRename doesn't scan; the scan holds only files mentioning the name; locals skip it. Brackets got their
  own grammar tokens (whole-call brace highlight fixed, `TealGrammarTest`). Root URI trailing "/" trimmed (Find
  Usages missed closed files, rename refused non-locals).
- **Ticket 06**, stale callers after a rename (ADR 0001 sixth to eighth amendments): saves rebuild only for
  changed modules; `workspace/didChangeWatchedFiles` for `**/*.tl` and `**/tlconfig.lua`;
  `workspace/semanticTokens/refresh` after server-started re-checks; open modules load from editor text (main
  env and scan); `teal/settle` from `TealSettleNotifier` (500 ms idle / 5000 ms max); `TealClosedFileSaver`.
  User checked it in the IDE (2026-12-07).
- Simplification pass: `syntax.parse` parses a copy of the tokens (tl's parser inserts tokens); `.lua` parses as
  Lua everywhere; `PluginResources`, `TealLuaRuntime` via `CapturingProcessHandler`, `HostEndpoint.problem()`.
- `./gradlew runClion`.

Bumped to 0.9.1 (never uploaded; contents are part of 0.10.0):

- Type names: declaration is Class name, every other use Class reference (enum, type alias too;
  interfaces keep Interface name for both, the platform has no reference key for them).
- Built-in types and the standard library get own keys (`TealColors`, Color Scheme | Teal page) falling back to
  Predefined symbol; shipped colors in `resources/colorSchemes/`. Unverified in the IDE: that Dark/Light
  inherit them. `stdlib.d.tl`/`prelude.d.tl` types count as built-in; `require` is a `keyword` token.

Released in 0.9.0 (on `main`, 2026-12-06), all tests green on Linux and Windows:

- Lua discovery works on Windows (`lua.exe`, `lua54.exe`...), Settings | Languages & Frameworks | Teal
  (interpreter, tl library: Auto / Bundled / file), failures say what was searched.
- No LuaRocks anywhere: tl 0.24.8 vendored in `third_party/tl/`, build via `scripts/teal-build.lua`,
  server picks its tl in `tl_select.tl` (ADR 0002 amendment).
- Lua 5.1/5.2 without compat53: `table.move`/`utf8.char` backfill in `tl_select.tl` and the build script.
- Windows server fixes: LSP header line endings (`rpc.tl`), native paths everywhere (`paths.tl`).
- Plugin renamed to "Teal V", own identity: id and Kotlin packages `com.vaderdev.teal`, vendor VaderDev,
  Gradle project `teal-intellij-v`. Installs beside Spacylab's Teal (uninstall that one: both claim `.tl`).
- Module folders: `Workspace.module_dirs` (include_dir, source_dir, root) feeds tl.path, the quick fix's
  module names and the not-found hint; require targets use `tl.search_module`.
