# Teal V for IntelliJ

Companion IntelliJ plugin for Teal (`.tl`). Thin Kotlin shell around LSP4IJ; all language
intelligence lives in the **Teal server**, an LSP server written in Teal and shipped compiled
to Lua. Vocabulary in `CONTEXT.md`, decisions in `docs/adr/` (read both before designing).

## Layout

- `src/main/teal/` - the Teal server. `server.tl` dispatches; `features.tl` (hover, definition,
  completion, Find Usages, Go to Implementation...), `semantic.tl`, `diagnostics.tl`,
  `requires.tl` (missing-require quick fix, require targets) answer; `workspace.tl` owns
  `tlconfig.lua`, open documents and the `tl` env; `lookup.tl` queries tokens and the type
  report; `lsp.tl` holds the LSP records (declare only what the server reads or writes).
- `src/main/kotlin/` - plugin side: LSP4IJ factory and `lua` discovery (`TealLuaRuntime`, also
  used by the tests), script extraction, TextMate bundle, semantic colors, icon, spellchecker.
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

## Releases

Version bump commit ("Bump version to X.Y.Z"): `pluginVersion` in `gradle.properties` plus a
user-facing line at the top of `changeNotes` in `build.gradle.kts`. When the feature set
changes, also the feature list in `README.md` and the `<description>` in `plugin.xml`.

## Agent skills

`.agents/skills/` holds the skills (pinned in `skills-lock.json`); `.claude/skills/` symlinks
into it. Vendored: don't edit them in place.

### Issue tracker

Issues and specs live as markdown files under `.scratch/<feature>/`. See `docs/agents/issue-tracker.md`.

### Triage labels

Default five canonical triage labels (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.

### Domain docs

Single-context layout: `CONTEXT.md` + `docs/adr/` at the repo root. See `docs/agents/domain.md`.
