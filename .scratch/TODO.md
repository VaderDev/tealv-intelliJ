# TODO

Where the work stands and what comes next. Updated at the end of every session turn; read this first.

Last updated: 2026-12-09 (debugger hover over literals; the attach wait moved to Settings | Teal with a
per-configuration override and "until stopped". `main` unpushed).
Earlier, 2026-12-08: document symbols, workspace symbols, rename conflict check; bumped to 0.12.0; Reformat Code
no longer marks an unchanged file modified; Plugin Verifier fixes, now 2025.1+.

## Next step

**Release 0.12.0** (user): first Marketplace upload as a new plugin, id `com.vaderdev.teal`.

1. Block closing tried in the IDE (user, 2026-12-07): works; so does Enter in `add[`. Still to try: the Enter
   refinements and attach retry below.
2. Push `main`.
3. `./gradlew buildPlugin` on Windows (has the settings-search index), upload
   `build/distributions/tealv-intellij-0.12.0.zip` at plugins.jetbrains.com (Upload plugin; later versions can go
   through `publishPlugin` with a token). The first upload's verifier report flagged an internal API (LangBundle)
   and deprecated calls: fixed, so 0.12.0 needs rebuilding and uploading again; since-build is now 251 (2025.1,
   user 2026-12-08: no 2024 support needed). The experimental `DebugAdapterDescriptorFactory` warnings stay on
   purpose: LSP4IJ's DAP API has no other entry point.

Not yet tried in the IDE: `local x = {|}` + Enter -> caret on an indented empty line, `}` below at the opener's level,
nothing splits in `-- {|}`; `cart:add("cheese",|)`, `cart:add(|)`, `cart[|]` + Enter -> caret at +2 with the closer
right after it; `---|` + Enter -> `--- |`. Reformat Code on `foo [ 2 ]` and `.scratch/formatting/sample.tl`
(untracked; the new spacing rules; the IDE had an old build when last tried), and the debugger's attach retry (item 2 below).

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

**Try in the IDE, the 2026-12-08 work** (user, 2026-12-08: Structure view and breadcrumbs, Go to Symbol and rename
work; the quick fix below still to try, with the declaring file closed and the server restarted: see the globals leak
under Then):
- Structure view (Alt+7), breadcrumbs, File Structure (Ctrl+F12) on a `.tl` file with a record holding an enum, a
  nested record, fields and method fields; method bodies (`function Player:update()`) beside the record; a local
  function inside a function; caret moves keep breadcrumbs in step; an edit updates the tree.
- Go to Symbol (Ctrl+Alt+Shift+N) / Search Everywhere: a field, a method, a nested type of a closed file, a symbol
  of an open file with unsaved edits; the first query after startup takes ~0.3 s here (every file's outline).
- Rename (Shift+F6) to a conflicting name shows the refusal (shadowed, capturing, an existing field or local); how
  LSP4IJ 0.21 shows a long message is unknown. A free name still renames, also across files.
- Alt+Enter on `unknown type X` for a global record declared inside `do ... end` offers its module.

## Then

Ranked 2026-12-07 (base functionality over extras, user 2026-12-06):

2. **Try the attach retry and the attach messages in CLion** (user; `.scratch/debugging/issues/10-retry-the-attach.md`
   and `07-attach-error-messages.md`, Verify): Debug before the host starts (attaches, "Attached after ..."), Stop
   while waiting, host not running (one red line), wrong port, host killed at a breakpoint (session ends), a compound
   of `hello --debug` and "Teal" with a wait covering the build. Also the 2026-12-09 settings: the Debugger group in
   Settings | Teal, "Use IDE settings (up to 10 s)" in the configuration and its override, Until stopped on both
   (console "(until stopped)", Stop ends it).
3. **Try the project index in the IDE** (`.scratch/project-index/`, on `main`): move a
   folder holding a module (Refactor | Move, and outside the IDE), then Alt+Enter on `unknown type X` offers
   the new module name; Find Usages still reaches closed files. Unverified: that LSP4IJ forwards folder
   events through the `**/*` create/delete watcher (read from its bytecode only), Windows.
4. **Globals leak between open files** (found 2026-12-08, user: later): the main env is shared, so a global an
   open file declares (`global record Point` in `src/shapes.tl`) is visible to every other open file without a
   `require`, and stays after the file closes until the env rebuilds. `main.tl` using `Point` shows no
   `unknown type Point` (the quick fix has nothing to fix), while `tl check main.tl` reports it. Fix: before a
   check, hide the globals of open files the checked one doesn't require (directly or not), as the scan already
   keeps unrequired files out; drop a file's globals on close (`forget_globals`). Test: open both, then main.tl
   alone; close shapes.tl. Workaround meanwhile: close the declaring file and restart the server.
5. **Missing-require quick fix, extended** (offered 2026-12-07): today only `unknown type X` gets it.
   Also `unknown variable: Player` (a global record used as a value, `Player.new()`), `global function` and
   global variables (the scan finds only `global record|enum|interface|type`), qualified `unknown type shop.Player`.
6. **Folding and selection ranges** (`foldingRange`, `selectionRange`): `function`/`if`/`record` ... `end`
   folding, Ctrl+W extend selection. Check first what IntelliJ's TextMate support already folds.
7. **Inlay hints** (`textDocument/inlayHint`): inferred types on `local x = ...`, loop variables, lambda
   parameters; the type report has them.
8. **CI**: GitHub Actions on Linux, Windows, macOS with Lua 5.1, 5.4, LuaJIT (`./gradlew test buildPlugin`),
    so Windows and macOS behavior stops depending on manual runs. Remote: `VaderDev/tealv-intelliJ`.

After those, roughly in order:

- **tl version download** in Settings: another `TlLibrary.Source` that yields a cached `tl.lua` path;
  versions from the repo's tags, file from `raw.githubusercontent.com/teal-language/tl/v<ver>/tl.lua` via the
  IDE's HTTP client (proxy), cached under the IDE system dir (`download/ToolCache`); offer only >= the bundled
  version.
- **Debugging, rest** (`.scratch/debugging/spec.md`, `map.md`): Teal-only debugging (plain `lua`, plugin-provided
  emmy_core). Maybe report upstream: emmylua_dap sends no `terminated` when reading from the host fails.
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
  The project index took the walk and reads (about 45 ms) out of it; the check of `tl.tl` remains. The conflict check
  (navigation ticket 07) adds 0.1 to 0.2 s: it re-checks only what the edits reach, `tl.tl` stays loaded.
- Live rename: declined, stays the dialog.
- Go to Symbol: LSP4IJ 0.21 ignores `containerName` and matches the bare name, so `Player.update` finds nothing;
  `update` does. The outline of tl.tl costs ~0.2 s (twice its parse), paid once per change of the file.
- macOS: a `tl` from `luarocks --local` (LUA_PATH only in shell rc files) is not seen when the IDE
  starts from the Dock; the server quietly uses the bundled tl. Workaround: the "tl.lua file" setting.
- Unexplained: `TealServerConnectionProviderTest` passed on Windows before the LSP line-ending fix
  although it reads the same framing. Look at it if anything framing-related comes back.
- Container: `buildSearchableOptions` needs fontconfig and fonts (`pacman -S ttf-dejavu`; fails with "Fontconfig head is null"); until then the
  container's gradle-home sets `tealSearchableOptions=false`, so its zips miss the settings-search index.

## Working notes

- `.build-linux/gradle-home/gradle.properties` (recreated 2026-12-08 after a container rebuild) sets `tealBuildDir`,
  `intellijPlatformCache` and `kotlin.project.persistent.dir` under this repo's `.build-linux/` and
  `tealSearchableOptions=false`, plus `org.gradle.java.installations.paths` at a JDK 21 under `~/.gradle/jdks` (foojay
  can't unpack one onto the Windows drive); also pass `--project-cache-dir .build-linux/project-cache`. A cold build
  takes ~10 min.
  Git has no identity in the container: commit with `git -c user.name=... -c user.email=...` as the history has it.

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

After the 0.12.0 bump (on `main`, unpushed; goes in the next version's change notes):

- **Attach wait in the IDE settings** (debugging ticket 10, comment 2026-12-09): Settings | Languages & Frameworks |
  Teal has a Debugger group with "Wait for the host" (seconds, or Until stopped); a "Teal" configuration ticks "Use
  IDE settings" by default and may override with its own seconds or Until stopped. Existing configurations follow
  the IDE wait now. Apply on Settings | Teal restarts the servers only when the interpreter or tl library changed.
  226 tests green; not tried in the IDE.

- **Unchanged file stays unmodified on Reformat Code** (`TealFormattingService`, ahead of LSP4IJ's): LSP4IJ
  passes the whole text even for no edits, and the platform's `Document.setText` counted as a change. Now an
  unchanged result applies nothing and shows the platform's green "No lines changed" hint (3 s), which it omits
  for external formatters. Still so in LSP4IJ 0.30.3. User checked in the IDE 2026-12-08.
- **Debugger hover over literals** (`evaluatable.tl`, `teal/evaluatableExpression`, `debug/TealVariableSupport`):
  LSP4IJ's hover took the word under the mouse, so `"north"` evaluated the global `north` (`{nil} nil`) and the
  `1` of `1.5` just `1`. The server now picks whole tokens: a literal as written (every string form, numbers,
  `true`/`false`/`nil`, enum values), or the name chain up to the name; nothing over operators, keywords,
  comments, `f().x`. Every value shows its type, `{integer} 399` too (LSP4IJ dropped it for strings,
  numbers, booleans), in the Variables view as well; `integer` for a number printed without fraction or
  exponent. Tables `{table} size = 3`, not emmy_core's `table(0x0x29113c0, size = 3)`. Type stays a prefix
  on purpose: a postfix (`62: integer`) would go into the value text, so Copy Value would copy it; a contents
  preview (`{10, 20, 30}`) would take an extra `variables` round trip per table. Server tests green on Lua 5.5, 5.1, LuaJIT; not tried in
  the IDE. Type names (`local d: Direction`) still evaluate as globals (nil).

In 0.12.0 (2026-12-08, bump committed, on `main`, unpushed):

- **Document symbols** (`.scratch/symbols/` ticket 01): `outline.tl`, a file's declarations as a tree; `symbols.tl`
  answers `textDocument/documentSymbol`. The project index caches the outline (`Index:outline`, was top-level
  `Index:declarations`), so the quick fix finds a global declared inside a block again.
- **Workspace symbols** (ticket 02): `workspace/symbol` over every file's outline; loose subsequence filter, the IDE
  re-matches and ranks.
- **Rename conflict check** (`.scratch/navigation/issues/07-rename-conflict-check.md`): the edited texts are
  re-checked in a fork of the env (`Workspace:recheck`); refused when a name would resolve elsewhere or tl reports
  something new (a `redeclaration` too, so adding shadowing alone is refused).
- Server tests green on Lua 5.5, 5.1, LuaJIT (128 `TealServerTest`); not tried in the IDE.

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
  Gradle project "Teal V - IntelliJ" (2026-12-07; plugin folder and zip named `tealv-intellij`, after the repo, via
  `intellijPlatform.projectName`). Installs beside Spacylab's Teal (uninstall that one: both claim `.tl`).
- Module folders: `Workspace.module_dirs` (include_dir, source_dir, root) feeds tl.path, the quick fix's
  module names and the not-found hint; require targets use `tl.search_module`.
