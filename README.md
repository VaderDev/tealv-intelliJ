# Teal for IntelliJ

A companion IntelliJ plugin bringing Teal (`.tl`) support to IntelliJ IDEA: syntax and semantic highlighting, inline diagnostics, hover, go-to-definition, completion, signature help, Find Usages, Go to Implementation and a missing-require quick fix. Architecture and rationale: [ADR 0001](docs/adr/0001-lsp-client-architecture-for-teal-plugin.md).

Language intelligence comes from the Teal server, a small LSP server written in Teal ([src/main/teal/](src/main/teal/)) on top of the `tl` compiler as a library, and shipped compiled to Lua. The plugin bundles it and runs it through [LSP4IJ](https://github.com/redhat-developer/lsp4ij). Highlighting has two layers: [vscode-teal](https://github.com/teal-language/vscode-teal)'s MIT-licensed TextMate grammar colors keywords, literals, function names and types as you type, and the Teal server's semantic highlighting then tells locals, parameters, globals, the standard library and fields apart. Both use the IDE's standard Language Defaults colors, so `.tl` files follow your color scheme the way Lua files do.

## Prerequisites

- Lua 5.1 to 5.5 or LuaJIT, and the `tl` rock, 0.24.8 or newer: for example `brew install lua luarocks`, then `luarocks install tl`. `tl` is pure Lua; nothing else is needed (no teal-language-server, no C rocks). The server refuses to start on an older `tl`.
- Which interpreter runs the server: the one set in Settings | Languages & Frameworks | Teal, or else the first on `PATH` that loads `tl` (`lua`, then `lua5.4`, `lua54` and similar versioned names; `.exe` on Windows). On macOS and Linux a login shell is asked too, for an IDE launched from the Dock. The settings page shows what was found, and a failed start says what was searched.
- On Windows, if `tl` lives in a separate rock tree (hererocks, `luarocks --tree`), either point the setting at that tree's own `lua.exe`, or expose the tree to your interpreter with `LUA_PATH_5_4` / `LUA_CPATH_5_4` (or the unversioned `LUA_PATH` / `LUA_CPATH`) and restart the IDE.
- A JDK 17 or newer to run Gradle (`JAVA_HOME` or `java` on `PATH`). The code compiles with a JDK 17 toolchain; Gradle uses an installed one or downloads it on the first build.

## Build

The Teal server is written in Teal ([src/main/teal/](src/main/teal/), [ADR 0002](docs/adr/0002-teal-server-written-in-teal.md)), and the build compiles it to Lua with [cyan](https://github.com/teal-language/cyan). Building needs, on `PATH`:

- `lua` with the `tl` rock at the version pinned by `tlVersion` in [gradle.properties](gradle.properties): `luarocks install tl 0.24.8`. The build fails on any other version.
- `cyan`: `luarocks install cyan`.

On Windows the build looks for `lua.exe` and luarocks' `cyan.bat` wrapper (any `PATHEXT` extension), and uses the environment Gradle runs in as is.

```bash
./gradlew buildPlugin
```

Type errors and warnings in the server fail the build. To check the server without Gradle, run `cyan build` at the repo root.

## Try it in a sandboxed IDE

```bash
./gradlew runIde
```
