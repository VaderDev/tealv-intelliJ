# Teal V for IntelliJ

Forked from Spacylab's [teal-intellij](https://github.com/Spacylab/teal-intellij).

A companion IntelliJ plugin bringing Teal (`.tl`) support to IntelliJ IDEA: syntax and semantic highlighting, inline diagnostics, hover, go-to-definition, completion, signature help, Find Usages, Go to Implementation and a missing-require quick fix. Architecture and rationale: [ADR 0001](docs/adr/0001-lsp-client-architecture-for-teal-plugin.md).

Language intelligence comes from the Teal server, a small LSP server written in Teal ([src/main/teal/](src/main/teal/)) on top of the `tl` compiler as a library, and shipped compiled to Lua. The plugin bundles it and runs it through [LSP4IJ](https://github.com/redhat-developer/lsp4ij). Highlighting has two layers: [vscode-teal](https://github.com/teal-language/vscode-teal)'s MIT-licensed TextMate grammar colors keywords, literals, function names and types as you type, and the Teal server's semantic highlighting then tells locals, parameters, globals, the standard library and fields apart. Both use the IDE's standard Language Defaults colors, so `.tl` files follow your color scheme the way Lua files do. The exceptions are built-in types (`string`, `integer`...) and the standard library (`ipairs`, `string.format`...): Language Defaults has a key for them but Darcula and Dark leave it unstyled, so they get their own under Settings | Editor | Color Scheme | Teal, with shipped colors.

## Prerequisites

- A Lua interpreter: Lua 5.1 to 5.5 or LuaJIT. Nothing else; LuaRocks is not needed. The plugin bundles `tl` 0.24.8, and a `tl` rock installed for your interpreter is used instead when it is at least that new, so diagnostics match the compiler you build with.
- Settings | Languages & Frameworks | Teal picks the interpreter (blank: the first on `PATH` that runs the server, trying `lua`, then versioned names like `lua5.4` and `lua54`; `.exe` on Windows) and the `tl` library (Auto, Bundled, or a `tl.lua` file, e.g. one your project vendors). The page shows what is in use, such as `Lua 5.4; tl 0.24.8 (bundled)`. On macOS and Linux a login shell is asked for `PATH` too, for an IDE launched from the Dock.

## Build

The Teal server is written in Teal ([src/main/teal/](src/main/teal/), [ADR 0002](docs/adr/0002-teal-server-written-in-teal.md)) and compiled to Lua at build time by [scripts/teal-build.lua](scripts/teal-build.lua) with the `tl` vendored in [third_party/tl/](third_party/tl/). Building needs:

- A JDK 17 or newer to run Gradle (`JAVA_HOME` or `java` on `PATH`). The code compiles with a JDK 17 toolchain; Gradle uses an installed one or downloads it on the first build.
- `lua` on `PATH` (`lua.exe` on Windows).

```bash
./gradlew buildPlugin
```

Type errors and warnings in the server fail the build. `./gradlew compileTeal` checks the server alone.

## Try it in a sandboxed IDE

```bash
./gradlew runIde
```
