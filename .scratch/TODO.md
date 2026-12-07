# TODO

Where the work stands and what comes next. Updated at the end of every session turn; read this first.

Last updated: 2026-12-07 (Enter closes blocks: a blank new line below a block's header gets its missing `end`, server
side, `TealEnterHandler` adds a line at the end of the text first; then bumped to 0.11.0, the first Marketplace release
(user, 2026-12-07; 0.10.0 and 0.9.1 were never uploaded, their changeNotes lines stay). `main` unpushed).

## Next step

**Release 0.11.0** (user): first Marketplace upload as a new plugin, id `com.vaderdev.teal`.

1. Try in the IDE: `local function add(x: any)|` + Enter -> caret indented, `end` below; same for `if a then`,
   `for ... do`, `repeat` (`until`), `local record R`, `else`; Enter above an existing `end` adds none; a new `if`
   inside a function above the function's `end` gets its own. At the very end of the file too (the plugin adds the
   line below first). Plus the Enter refinements and attach retry below, not yet tried.
2. Push `main`.
3. `./gradlew buildPlugin` on Windows (has the settings-search index), upload
   `build/distributions/teal-intellij-v-0.11.0.zip` at plugins.jetbrains.com (Upload plugin; later versions can go
   through `publishPlugin` with a token).

Not yet tried in the IDE: `local x = {|}` + Enter -> caret on an indented empty line, `}` below at the opener's level,
nothing splits in `-- {|}`; `cart:add("cheese",|)`, `cart:add(|)`, `cart[|]` + Enter -> caret at +2 with the closer
right after it; `---|` + Enter -> `--- |`. Reformat Code on `foo [ 2 ]`, and the debugger's attach retry (item 2 below).

What to try (`.scratch/formatting/spec.md`, "Indentation while typing"):
- Enter after `function f()`, `if a then`, `local t = {`, `foo(a,` (+2, hanging), `local s = a ..` (+2), inside a
  record; Enter in the middle of a call's arguments.
- Typing `end`, `else`, `until`, `}` on a line of their own dedents at the last letter; `en`, `endpoint` don't stay
  dedented after Enter.
- Typing doesn't lag (each `d`/`e`/`l` is a synchronous request; checks now wait for the next message, ADR 0001
  ninth amendment); diagnostics still appear promptly after typing stops.
- Caret lands after the new indent, also when Enter splits a line. Unverified: what LSP4IJ does when the server
  doesn't answer within 500 ms (should keep the TextMate indent).

Release checks done for 0.10.0 (user, 2026-12-07): ticket 06 rename, Lua discovery, `./gradlew runClion`,
`./gradlew test` on Windows.

## Then

Ranked 2026-12-07 (base functionality over extras, user 2026-12-06):

2. **Try the attach retry and the attach messages in CLion** (user; `.scratch/debugging/issues/10-retry-the-attach.md`
   and `07-attach-error-messages.md`, Verify): Debug before the host starts (attaches, "Attached after ..."), Stop
   while waiting, host not running (one red line), wrong port, host killed at a breakpoint (session ends), a compound
   of `hello --debug` and "Teal" with a wait covering the build.
3. **Document symbols** (`textDocument/documentSymbol`): Structure view, breadcrumbs, File Structure
   popup (Ctrl+F12), all empty for `.tl` today. Records (nested), enums, interfaces, functions, methods,
   top-level locals; names and positions are in tl's type report / `symbols_by_file`.
4. **Try the project index in the IDE** (`.scratch/project-index/`, on `main`): move a
   folder holding a module (Refactor | Move, and outside the IDE), then Alt+Enter on `unknown type X` offers
   the new module name; Find Usages still reaches closed files. Unverified: that LSP4IJ forwards folder
   events through the `**/*` create/delete watcher (read from its bytecode only), Windows.
5. **Workspace symbols** (`workspace/symbol`): Go to Symbol / Search Everywhere for `.tl`, from the project
   index's declarations (`Index:declarations`; top-level only so far: add nested types and record fields).
6. **Missing-require quick fix, extended** (offered 2026-12-07): today only `unknown type X` gets it.
   Also `unknown variable: Player` (a global record used as a value, `Player.new()`), `global function` and
   global variables (the scan finds only `global record|enum|interface|type`), qualified `unknown type shop.Player`.
7. **Folding and selection ranges** (`foldingRange`, `selectionRange`): `function`/`if`/`record` ... `end`
   folding, Ctrl+W extend selection. Check first what IntelliJ's TextMate support already folds.
8. **Inlay hints** (`textDocument/inlayHint`): inferred types on `local x = ...`, loop variables, lambda
   parameters; the type report has them.
9. **CI**: GitHub Actions on Linux, Windows, macOS with Lua 5.1, 5.4, LuaJIT (`./gradlew test buildPlugin`),
    so Windows and macOS behavior stops depending on manual runs. Remote: `VaderDev/teal-intellij-v`.

After those, roughly in order:

- **tl version download** in Settings: another `TlLibrary.Source` that yields a cached `tl.lua` path;
  versions from the repo's tags, file from `raw.githubusercontent.com/teal-language/tl/v<ver>/tl.lua` via the
  IDE's HTTP client (proxy), cached under the IDE system dir (`download/ToolCache`); offer only >= the bundled
  version.
- **Debugging, rest** (`.scratch/debugging/spec.md`, `map.md`): Teal-only debugging (plain `lua`, plugin-provided
  emmy_core). Maybe report upstream: emmylua_dap sends no `terminated` when reading from the host fails.
- **Rename conflict check**: a new name may shadow or be shadowed.
- **Type hierarchy** (records `is` interfaces) and **call hierarchy**.
- **Doc comments ticket 06**: color `@param`/`@return`... via semantic tokens -> `DOC_COMMENT_TAG` (needs triage).
- **Formatting round 3** (user asked 2026-12-06; not specified, ranked by Claude's guess at value): line breaks
  past a right margin (breaks "never moves code between lines" on purpose; needs a width); blank lines (collapse
  runs, none at a block's start or end, final newline: LSP `insertFinalNewline`/`trimFinalNewlines`, if LSP4IJ
  sends them, unchecked); a Teal Code Style page (or `.editorconfig`/`tlconfig.lua` keys) for margin,
  continuation levels, brace padding, keyword spacing; comments (`--x` -> `-- x`, aligned trailing comments),
  `not(x)`. Also floated: sorting requires, quote style.
- **Lua without a Lua plugin?** Open question, options A/B/C in `.scratch/debugging/map.md`. Leaning: keep
  EmmyLua2 for `.lua` editing for now.

## Known gaps (decided to leave for now)

- Indentation while typing in tl.tl (15k lines): Enter inside its 7245-line top-level statement (line 7740) still
  costs the lex and parse of that whole statement: median 70 ms, max ~155 ms in the container on Lua 5.5 (LuaJIT
  32 ms), was 147 ms (61 ms on the user's machine). Statements of usual size: 0.5 ms, was 52 ms (the full-file
  lex is gone: lexing starts at the last piece start, kept while the text up to it is unchanged). Under LSP4IJ's
  500 ms limit. Few-ms there needs a piece smaller than the top-level statement (cached per-line block stacks).
  **Later (user, 2026-12-07): async on-type.** LSP4IJ 0.21 blocks the EDT in a write action up to 500 ms per
  Enter/closer (`LSPServerSideOnTypeFormattingHelper`, `future.get(500 ms)`), also while the server runs a check.
  Plan: reproduce that freeze first (on-type sent during a check of a big file); then own Enter/typed handlers
  calling `LSPOnTypeFormattingSupport.onTypeFormatting` without waiting, applying only if the document stamp is
  unchanged; LSP4IJ's handler off via `LSPOnTypeFormattingFeature.isSupported`. ~100 lines Kotlin, no server change.
  Spike first: does the support still send with the feature off; do our handlers run after TextMate's indent.
  ADR 0001 amendment.
- Indentation while typing takes the code from the last line starting in column 1 with a statement; in code whose
  inner lines also start there (or a long string's lines), it starts too late.

- Highlight usages counts the first name of `a, b = 1, 2` as a read.
- Rename of a non-local scans on confirm (0.9 to 1.8 s in this repo, dominated by `third_party/tl/tl.tl`).
  The project index took the walk and reads (about 45 ms) out of it; the check of `tl.tl` remains.
- The project index finds declarations in top-level statements only: the quick fix no longer finds a global
  declared inside a block (`do global record X ... end`), which its line scan did. Live rename: declined, stays the dialog.
- macOS: a `tl` from `luarocks --local` (LUA_PATH only in shell rc files) is not seen when the IDE
  starts from the Dock; the server quietly uses the bundled tl. Workaround: the "tl.lua file" setting.
- Unexplained: `TealServerConnectionProviderTest` passed on Windows before the LSP line-ending fix
  although it reads the same framing. Look at it if anything framing-related comes back.
- Container: `buildSearchableOptions` needs fontconfig and fonts (`pacman -S ttf-dejavu`; fails with "Fontconfig head is null"); until then the
  container's gradle-home sets `tealSearchableOptions=false`, so its zips miss the settings-search index.

## Working notes

- `.build-linux/gradle-home/gradle.properties` still points at `/home/agent/project/teal-intellij-v/.build-linux/`
  (the folder before the rename), so container builds and test results land there. Works; fix the paths when a cold
  cache rebuild is acceptable.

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

In 0.10.0 too, committed after the bump (on `main`, unpushed):

- **Project index** (`index.tl`, ADR 0001 tenth amendment, `.scratch/project-index/`): workspace files with each
  file's words and top-level declarations, built on first use (this repo: ~90 ms), kept current by document
  edits and watched changes; a third watcher (`**/*`, create/delete) carries folder moves. The quick fix and the
  Find Usages/rename scan use it instead of a walk and a read of every file per request. Server tests green on
  Lua 5.5, 5.1, LuaJIT.
- **Attach retry and readable attach errors** (debugging tickets 10 and 07): a refused attach is retried for the
  "Teal" configuration's new "Wait for the host" (10 s), so a compound configuration can start host and debugger;
  ticket 06 superseded. Failures print one plain line by kind instead of two wrapped exceptions; a host killed
  mid-session ends the session. Not tried in the IDE.
- **Enter refinements** (2026-12-07, second round): only braces split (`TealEnterHandler`); a carried
  `)`/`]`/`}` hugs the caret at the content level; `(`/`[` contents at +2 wherever they open (Reformat Code too);
  `---` continues on Enter. Server tests on Lua 5.5, 5.1, LuaJIT; not tried in the IDE. The messy `cart[|]` split the
  user saw (blank line plus caret mid-indent) is gone with `[` no longer split; its cause wasn't found.
- **Enter between braces** (`TealEnterHandler`): `{|}` + Enter splits into three lines. The plugin
  moves the closer down before the Enter (LSP4IJ puts the caret past any edit starting at it, so the server can't);
  the server re-indents a closer line below a blank new line. Server tests only; not tried in the IDE.
- **No spaces in index brackets**: `foo [ 2 ]` -> `foo[2]`; table keys keep their outer spaces.

- **No stale globals**: a check drops the file's globals from its last check first (`forget_globals`: those whose
  type the file wrote). Before, they stayed until a rebuild: `function do` typed above an `end` (a `.lua` file)
  left a global named `end` that the completion popup offered, so Enter after a typed `end` accepted it instead
  of breaking the line; `global x: integer` edited to `string` reported a redeclaration; a renamed global stayed
  defined. Worse since saves rebuild only for changed modules.

- **On-type speedups**: `syntax.first_tokens` walks each subtree once (was once per enclosing statement;
  Reformat Code on tl.tl 481 -> 387 ms, breakpoints use it too); Enter lexes from the last piece start, not the
  whole file. Same edits on tl.tl; tests green on Lua 5.5, 5.1, LuaJIT.
- **Indentation while typing** (`format.on_type`, `textDocument/onTypeFormatting`): Enter and typed closers get
  Reformat Code's levels from the code above the caret; edits' checks deferred to the next message (ADR 0001 ninth
  amendment). Server tests green on Lua 5.5, 5.1, LuaJIT. Doc comments ticket 05 (skeleton on Enter after `---`)
  can now use the same handler: LSP4IJ puts the caret at the end of an edit that covers it, so the skeleton's caret
  placement needs no completion snippet.

In 0.10.0 (bump committed, not yet uploaded):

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
  Gradle project "Teal V - IntelliJ" (2026-12-07; plugin folder and zip keep `teal-intellij-v` via
  `intellijPlatform.projectName`). Installs beside Spacylab's Teal (uninstall that one: both claim `.tl`).
- Module folders: `Workspace.module_dirs` (include_dir, source_dir, root) feeds tl.path, the quick fix's
  module names and the not-found hint; require targets use `tl.search_module`.
