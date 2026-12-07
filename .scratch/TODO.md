# TODO

Where the work stands and what comes next. Updated at the end of every session turn; read this first.

Last updated: 2026-12-07 (ticket 06, second round committed: open documents are the source of their modules,
the plugin sends `teal/settle` 500 ms after typing pauses (at most every 5 s while it doesn't) and keeps `.tl`
files no editor shows saved; IDE check pending.
`./gradlew runClion` committed: sandboxed CLion, not yet run by the user on Windows. Codebase simplification pass
committed ("Parse copies of the tokens..."), 168 tests green on Linux; its `TealLuaRuntime` probe change is unchecked on macOS/Windows.
Debugger attach retry is the high priority; otherwise base functionality over extras such as formatting).

## Next step

**Publish 0.9.1** (user): first Marketplace upload as a new plugin, id `com.vaderdev.teal`, zip from
`./gradlew buildPlugin` on Windows (has the settings-search index). Push `main` first.

## Then

Base functionality first (user, 2026-12-06), in this order:

1. **Debugger: retry the attach when it fails on start** (high priority, user 2026-12-07). Today a "Teal"
   debug session whose first connect to the host's emmy_core fails (host still starting, port not open yet)
   just ends with the error. Retry for a few seconds before giving up; the console shows the attempts, cancel
   stops them. Safe under the spec's "no test connection" rule only while the failure is a refused connect
   (nothing listening, so emmy_core never saw it). Overlaps ticket 06 (wait for the host's port by polling the
   socket table): a retry may cover its compound-configuration case without the netstat parsing; settle which
   before building either. Final failure gets ticket 07's message. Needs a ticket in `.scratch/debugging/issues/`.
2. **Rename and highlight usages** done (`.scratch/navigation` tickets 04/05, committed on `main`, unreleased).
   User checked both in the IDE on 2026-12-07: they work. Since then: prepareRename no longer scans (dialog opens at once),
   the scan is narrowed to files mentioning the name, `function M.f()` renames, and locals skip the scan
   entirely (rename and Find Usages of a local: ~2 s -> instant here). Rename of a non-local still scans on
   confirm (0.9 to 1.8 s in this repo, dominated by `third_party/tl/tl.tl`). Live rename: declined, stays the
   dialog. The whole-call highlight in an argument list (`render(greet, cart)`) was the grammar, not our
   feature: brackets shared a token with the arguments and IntelliJ's TextMate brace matcher painted the
   whole token; fixed in the vendored grammar (`TealGrammarTest` pins it). The later changes are taken as
   passed until the user reports a problem.
   **Fixed after the user's report (committed):** non-local rename refused, or missed closed files, in the
   IDE: LSP4IJ sends the root URI with a trailing "/", so `Workspace:contains` rejected every file (and module
   paths had doubled separators, breaking cross-file matches). `paths.directory` trims it; the test harness now
   sends the root as LSP4IJ does (22 server tests failed with it before the fix). Re-check after a rename was
   slow: every save rebuilt the env; now a save rebuilds only when a loaded module changed on disk (ADR 0001
   sixth amendment), two saves 1.67 s -> 0.73 s here. First cut compared only the saved file, so a rename's
   closed callee kept its old name in the env until the next rebuild (user's report: the new call stayed
   unknown, colored as a plain member); every loaded module is compared now.
   **Ticket 06 fixed (uncommitted, user's IDE check pending)** (`.scratch/navigation/issues/06-rename-leaves-callers-stale.md`):
   renaming `cart:add` from the open `hello-shop.tl` (`../teal`) left `invalid key 'asd'` errors and the plain
   member color until a save. The server now registers `workspace/didChangeWatchedFiles` (`**/*.tl`,
   `**/tlconfig.lua`; ADR 0001 seventh amendment), captures module text as tl reads it, and sends
   `workspace/semanticTokens/refresh` after re-checks it starts. To check in the IDE: the ticket's repro, no
   error and the member function color on `cart:asd` with hello-shop.tl unsaved; also a `tlconfig.lua` edit.
   **User, after b7ce6e5: still slow to recover, color never recovers; `cart.tl` was open too.** Server side is
   9 ms once told. Causes: LSP4IJ's rename edits documents without saving (`applyWorkspaceEdit`, save=false),
   so a closed `cart.tl` reached disk only at IDE autosave; an open one reached the env only at its save.
   **Second round (committed, ADR 0001 eighth amendment, user chose the design and timings):** the env loads
   an open module from its editor text; `teal/settle` (sent by `TealSettleNotifier` through `Debouncer`, 500 ms
   idle / 5000 ms max) rebuilds when a require would load other text; `TealClosedFileSaver` saves a `.tl` file
   no editor shows as soon as it changes or its last tab closes. Tests green on Linux (5.5, 5.1, LuaJIT).
   **To check in the IDE:** the rename with `cart.tl` open and closed; callers and colors should update ~0.5 s
   after it; closing an edited tab writes the file; renaming again right after a rename edits every file (the
   scan loads open modules' editor text too since the user's "only renames one" report, fixed and committed).
3. **Document symbols** (`textDocument/documentSymbol`): Structure view, breadcrumbs, File Structure
   popup (Ctrl+F12), all empty for `.tl` today. Records (nested), enums, interfaces, functions, methods,
   top-level locals; names and positions are in tl's type report / `symbols_by_file`.
4. **Workspace symbols** (`workspace/symbol`): Go to Symbol for `.tl`. Can reuse the scan env Find Usages
   builds; mind the first-call cost on big projects.
5. **Files changed on disk** done with ticket 06 (uncommitted): watched `.tl` and `tlconfig.lua` changes rebuild
   the env when a require would load something else, or the config changed.

Then the queue as agreed before:

6. **tl version download** in Settings (agreed as the next feature): another `TlLibrary.Source`
   that yields a cached `tl.lua` path; versions from the repo's tags, file from
   `raw.githubusercontent.com/teal-language/tl/v<ver>/tl.lua` via the IDE's HTTP client (proxy),
   cached under the IDE system dir; offer only >= the bundled version.
7. **Debugging `.tl` in embedding hosts** (attach mode first, user's priority): specified in
   `.scratch/debugging/spec.md`. Plugin registers an LSP4IJ debug adapter (emmylua_dap, fetched pinned
   on first Debug, claims `.tl` + `.lua`) and a "Teal" run configuration connecting to the host's
   emmy_core (default `127.0.0.1:9966`). Reference host: the user's `teal` repo (`hello --debug`).
   ADR 0001 fifth amendment. Tickets 03 (`download/ToolCache`, also the base for the tl version
   download above) and 04 (`debug/`: adapter, installer, "Teal" run configuration) committed on `main`
   (unreleased); **debugging works in CLion** (user, 2026-12-06; edge-case results on ticket 04). **09** done
   (committed on `main`, unreleased): breakpoints on lines that never run move, per the server's
   `teal/breakpointLines`; user checked it in CLion and on Windows.
   **05** (docs) done 2026-12-07: README Debugging section. Next: 07 (readable attach errors), 06 (wait for the host's port, for compound configurations). Teal-only debugging (plain `lua`, plugin-provided emmy_core) comes
   after; notes in the map.
8. **Formatting `.tl`** done (committed on `main`, unreleased): Reformat Code (file, selection) from the
   server's `format.tl`; rules in `.scratch/formatting/spec.md`. User tested the first round in the IDE; the
   later rules (colons, braces, calls, wrapped lines at +2) are taken as passed until they report a problem.
   **Round 2** (issue 02, committed; IDE testing taken as passed, user reports failures): a file with syntax errors formats
   per top-level statement (broken ones stay as written), a hanging bracket's lines at +2, one space around
   control-structure keywords (`if (a)`, `while (x)`, `in`, `do`, `then`...) and after `local`/`return`.
   **Next** (user asked for it, 2026-12-06; not specified, ranked by Claude's guess at value):
   1. Line breaks: wrap past a right margin (arguments, tables, operator chains, using the +2/hanging rules),
      maybe split and join statements. Breaks the "never moves code between lines" rule on purpose; needs a width.
   2. Enter and typing from the server (`textDocument/onTypeFormatting`): today Enter follows the TextMate
      `indentationRules`, which know neither +2 continuation nor hanging brackets, so typing and Reformat Code
      disagree; also dedent on typing `end`/`else`/`until`. Same LSP route as doc-comments ticket 05.
   3. Blank lines: collapse runs, none at a block's start or end, final newline (LSP `insertFinalNewline`,
      `trimFinalNewlines`, if LSP4IJ sends them: unchecked).
   4. Settings: a Teal Code Style page (or `.editorconfig`/`tlconfig.lua` keys) for right margin, continuation
      levels, brace padding, keyword spacing; the indent already comes from the IDE.
   5. Comments and leftovers: `--x` -> `-- x`, aligning a run of trailing comments, spacing in `[ ]`, `not(x)`.
   Also floated: sorting requires (Cerulean does), quote style.
9. **Lua without a Lua plugin?** Open question, options A/B/C in `.scratch/debugging/map.md`
   (Not yet specified). Leaning: keep EmmyLua2 for `.lua` editing for now.
10. **Doc comments** stage 1 done (merged on `main`, unreleased; user: "works, good enough first stage"):
   hover shows the declaration's doc under a `---` rule, the completion popup via `completionItem/resolve`;
   Doxygen tags rendered (`docs.tl`). Stage 2 tickets in `.scratch/doc-comments/`, needing triage:
   **05** Doxygen skeleton on Enter after `---` above a function (on-type formatting on `\n`; caret
   placement to prototype first), **06** color `@param`/`@return`... in doc comments (semantic tokens ->
   `DOC_COMMENT_TAG`).

## Known gaps (decided to leave for now)

- Rename has no conflict check (a new name may shadow or be shadowed). Highlight usages counts the
  first name of `a, b = 1, 2` as a read.
- Missing-require quick fix (offered to extend on 2026-12-07, no answer yet): only `unknown type X` gets it.
  `unknown variable: Player` (a global record used as a value, `Player.new()`) gets nothing, and the scan finds
  only `global record|enum|interface|type`, not `global function` or global variables. Qualified
  `unknown type shop.Player` doesn't match either. Each request walks the project with `find`/`dir`, no index.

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
  first on PATH. All passed on 2026-12-06.
- Dev loop without IDE restarts: `./gradlew runIde` (IC) or `runClion` (CLion: `clionVersion`, or the install at
  `tealClionPath`), then `prepareSandbox` / `prepareSandbox_runClion` + refocus reloads the plugin (dynamic plugin,
  auto-reload). Checked here only that the runClion sandbox gets lsp4ij and the plugin; the CLion launch itself and
  the reload are unverified until the user runs it on Windows.
- The user runs Windows tests from MSYS2 (`./gradlew test`); Gradle prints full failure messages,
  and server test failures carry the server's stderr.

## Done

Simplification pass (on `main`, unreleased, 2026-12-07), 168 tests green on Linux:

- `syntax.parse` parses a copy of the tokens: tl's parser inserts tokens (`;` before a line opening with `(`,
  error-recovery closers), and check_in, semantic and table_keys used to grow the shared `check.tokens` with
  every parse. `.lua` now parses as Lua everywhere; a parser crash is a parse error at 1:1.
- Plugin: `PluginResources` for jar extraction, `TealLuaRuntime` probes via `CapturingProcessHandler`
  (macOS login-shell and Windows lookup unchecked by the user), `HostEndpoint.problem()`, shared `luaRuntime()`
  in tests. Left alone on purpose: CompileTeal's login-shell/PATH lookup (build script can't use plugin classes).

Released in 0.9.1 (on `main`, 2026-12-06), tests green on Linux; Windows and the IDE not checked yet:

- Type names: declaration is Class name, every other use Class reference (enum, type alias too;
  interfaces keep Interface name for both, the platform has no reference key for them).
- Built-in types (`string`, `number`, `integer`, `boolean`, `any`, `thread`) are `type` + `defaultLibrary`
  tokens. Built-in types and the standard library get own keys (`TealColors`, Color Scheme | Teal page)
  falling back to Predefined symbol, which Darcula/Dark leave unstyled; shipped colors in
  `resources/colorSchemes/` (built-in type 75DFDF in Darcula, 1C7D7D in Default; stdlib italic in
  Darcula, nothing in Default since its Predefined symbol is italic already). Unverified in the IDE:
  that Dark/Light inherit them.
- Types declared in `stdlib.d.tl` or `prelude.d.tl` (`metatable<T>`, `FILE`) are built-in types too.
- `require` (the stdlib global, not a shadowing local) is a `keyword` token -> Keyword.
- Color Scheme | Teal preview shows `require`, `metatable<>` and `setmetatable`; its test runs the
  IDE's `HighlightsExtractor` on it.

Released in 0.9.0 (on `main`, 2026-12-06), all tests green on Linux and Windows:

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
- Research: breakpoints in `.tl` files (`.scratch/debugging/`).
- Plugin renamed to "Teal V", own identity: id and Kotlin packages `com.vaderdev.teal`, vendor VaderDev,
  Gradle project `teal-intellij-v`. Installs beside Spacylab's Teal (uninstall that one: both claim `.tl`).
  LICENSE keeps Spacylab's notice (MIT) next to VaderDev's. Language-facing labels stay "Teal".
- Container builds skip the settings-search index via `tealSearchableOptions=false`.
- Module folders: `Workspace.module_dirs` (include_dir, source_dir, root) feeds tl.path, the quick fix's
  module names and the not-found hint; require targets use `tl.search_module` (ticket 05's root-only,
  `.tl`-first rules superseded: `.d.tl` first like tl, rocks via package.path resolve too).
