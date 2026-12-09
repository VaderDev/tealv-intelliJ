# Teal V - IntelliJ

Companion IntelliJ plugin for Teal (`.tl`). Thin Kotlin shell around LSP4IJ; all language
intelligence lives in the **Teal server**, an LSP server written in Teal and shipped compiled
to Lua. Vocabulary in `CONTEXT.md`, decisions in `docs/adr/` (read both before designing).

## Layout

- `src/main/teal/` - the Teal server. `server.tl` dispatches; `features.tl` (hover, definition,
  completion, highlight usages, Find Usages, rename, Go to Implementation...), `semantic.tl`,
  `diagnostics.tl`, `requires.tl` (missing-require quick fix, require targets), `format.tl`
  (Reformat Code, indentation while typing), `breakpoints.tl` (`teal/breakpointLines` for the debugger), `evaluatable.tl` (`teal/evaluatableExpression`,
  what a debugger hover evaluates) answer; `docs.tl`
  reads doc comments; `workspace.tl` owns `tlconfig.lua`, open documents and the `tl` env;
  `index.tl` is the project index (workspace files, their words and top-level declarations);
  `lookup.tl` queries tokens and the type report, `syntax.tl` mirrors tl's parse tree; `lsp.tl`
  holds the LSP records (declare only what the server reads or writes). Plumbing: `rpc.tl`,
  `json.tl`, `uri.tl`, `paths.tl` (native paths), `tl_select.tl` (which `tl` to load).
- `src/main/kotlin/` - plugin side: LSP4IJ factory and `lua` discovery (`TealLuaRuntime`, also
  used by the tests), Settings page (`TealConfigurable`, `TlLibrary`), script extraction,
  TextMate bundle, semantic colors and the Color Scheme | Teal page, icon, spellchecker,
  `TealEnterHandler` (Enter leaves a line below for the server's edits: `{|}` splits, end of text gets one).
  `server/` also holds two document listeners: `TealClosedFileSaver` (keeps `.tl` files no
  editor shows saved) and `TealSettleNotifier` (`teal/settle` once typing pauses, via `Debouncer`), plus
  `TealFormattingService` (LSP4IJ's Reformat Code, but an unchanged result leaves the document alone).
  `debug/` - the "Teal" run configuration and LSP4IJ debug adapter (emmylua_dap), plus
  `BreakpointMover` asking the server where breakpoints go and `TealVariableSupport` asking what a hover
  evaluates (both through `TealDebugServer`); `download/` - pinned, hash-checked
  tool downloads into the IDE system folder.
- `src/main/resources/teal-textmate-bundle/` - vendored vscode-teal grammar, edited in place.
  Every edit gets a row in `CHANGES-vscode-teal.md`.
- `src/test/kotlin/.../server/TealServerTest.kt` - drives a real `lua server.lua` over stdio;
  the default home for a new server test.
- `src/test/teal/*_test.tl` - Lua-level unit tests for logic too fine-grained for LSP requests;
  each needs a case in `TealServerLuaTest`.

## Build and test

```bash
./gradlew test buildPlugin
```

- Needs `lua` (5.1 to 5.5 or LuaJIT) and a JDK 17+ to run Gradle; no LuaRocks. `tl` is vendored in
  `third_party/tl/` (byte-exact, don't edit); `scripts/teal-build.lua` compiles with it (ADR 0002 amendment).
- `./gradlew compileTeal` type-checks the server alone. `tlconfig.lua` turns
  most warnings into errors, so an unused local fails the build.
- Server tests `assumeTrue` a working `lua` and skip otherwise: a green run without
  them proves nothing about the server. Report it as unverified.
- Generated output (`tl_pin.lua`, `files.txt`, the compiled scripts) lands in
  `build/generated/`; never commit Lua for the server (vendored `tl.lua` aside).
- Target is Lua 5.1 codegen with no compat shim: the server must run on Lua 5.1 to 5.5 and
  LuaJIT, with no native modules.

## Platform API: no `@ApiStatus.Internal`, no deprecated

Marketplace's verifier flags an upload using either; it failed twice already (`LangBundle`, then
`XValuePresentation.isAsync()` forwarded by a delegating wrapper). Neither compiler nor tests catch it.

- Overriding counts as using. A wrapper or subclass forwards only members that are public API.
- Check before touching an unfamiliar platform member. On the jar (`ideaIC-<ver>/lib/*.jar` in the Gradle
  cache's `transforms/`): `javap -v -cp <jar> <class> | grep -E '^  (public|protected)|ApiStatus\$'`;
  an `ApiStatus$Internal` line marks the member just above it.
- `@ApiStatus.Experimental` only where nothing else exists (LSP4IJ's DAP API, on purpose).

## Releases

Version bump commit ("Bump version to X.Y.Z"): `pluginVersion` in `gradle.properties` plus a
`<b>X.Y.Z</b>` entry at the top of `changeNotes` in `build.gradle.kts`: terse `<li>` items, user-facing,
no explanations. Notes list published versions only (from 0.12.0, the first); a version never
uploaded folds into the next one that is. When the feature set changes, also the feature list in
`README.md` and the `<description>` in `plugin.xml`.

## Agent skills

`.agents/skills/` holds the skills (pinned in `skills-lock.json`); `.claude/skills/` symlinks
into it. Vendored: don't edit them in place.

### Issue tracker

Issues and specs live as markdown files under `.scratch/<feature>/`. See `docs/agents/issue-tracker.md`.

### Triage labels

Default five canonical triage labels (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.

### Domain docs

Single-context layout: `CONTEXT.md` + `docs/adr/` at the repo root. See `docs/agents/domain.md`.
