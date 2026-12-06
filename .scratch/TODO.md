# TODO

Where the work stands and what comes next. Updated at the end of every session turn; read this first.

Last updated: 2026-12-06 (doc comments stage 1 checked by the user, stage 2 tickets 05/06 written; formatting `.tl` committed, IDE testing taken as passed until the user says otherwise; formatting round 2 committed, likewise taken as passed).

## Next step

**Publish 0.9.1** (user): first Marketplace upload as a new plugin, id `com.vaderdev.teal`, zip from
`./gradlew buildPlugin` on Windows (has the settings-search index). Push `main` first.

## Then

1. **tl version download** in Settings (agreed as the next feature): another `TlLibrary.Source`
   that yields a cached `tl.lua` path; versions from the repo's tags, file from
   `raw.githubusercontent.com/teal-language/tl/v<ver>/tl.lua` via the IDE's HTTP client (proxy),
   cached under the IDE system dir; offer only >= the bundled version.
2. **Debugging `.tl` in embedding hosts** (attach mode first, user's priority): specified in
   `.scratch/debugging/spec.md`. Plugin registers an LSP4IJ debug adapter (emmylua_dap, fetched pinned
   on first Debug, claims `.tl` + `.lua`) and a "Teal" run configuration connecting to the host's
   emmy_core (default `127.0.0.1:9966`). Reference host: the user's `teal` repo (`hello --debug`).
   ADR 0001 fifth amendment. Tickets 03 (`download/ToolCache`, also the base for the tl version
   download above) and 04 (`debug/`: adapter, installer, "Teal" run configuration) committed on `main`
   (unreleased); **debugging works in CLion** (user, 2026-12-06; edge-case results on ticket 04). **09** done
   (committed on `main`, unreleased): breakpoints on lines that never run move, per the server's
   `teal/breakpointLines`; user checked it in CLion and on Windows.
   Next: 07 (readable attach errors), 05 (docs), 06 (wait for the host's port, for compound configurations). Teal-only debugging (plain `lua`, plugin-provided emmy_core) comes
   after; notes in the map.
3. **Formatting `.tl`** done (committed on `main`, unreleased): Reformat Code (file, selection) from the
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
4. **Lua without a Lua plugin?** Open question, options A/B/C in `.scratch/debugging/map.md`
   (Not yet specified). Leaning: keep EmmyLua2 for `.lua` editing for now.
5. **Doc comments** stage 1 done (merged on `main`, unreleased; user: "works, good enough first stage"):
   hover shows the declaration's doc under a `---` rule, the completion popup via `completionItem/resolve`;
   Doxygen tags rendered (`docs.tl`). Stage 2 tickets in `.scratch/doc-comments/`, needing triage:
   **05** Doxygen skeleton on Enter after `---` above a function (on-type formatting on `\n`; caret
   placement to prototype first), **06** color `@param`/`@return`... in doc comments (semantic tokens ->
   `DOC_COMMENT_TAG`).

## Known gaps (decided to leave for now)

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
- The user runs Windows tests from MSYS2 (`./gradlew test`); Gradle prints full failure messages,
  and server test failures carry the server's stderr.

## Done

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
