# Teal V - IntelliJ

Forked from Spacylab's [teal-intellij](https://github.com/Spacylab/teal-intellij). Both plugins open `.tl` files, so uninstall that one first.

A companion IntelliJ plugin bringing Teal (`.tl`) support to IntelliJ IDEA, CLion and the other IntelliJ-based IDEs:

- Syntax and semantic highlighting.
- Inline diagnostics from the `tl` type checker.
- Hover with the declaration's doc comment (markdown, Doxygen tags such as `@param` rendered); the completion popup shows it too.
- Go to definition, also from a `require("...")` string to the module's file; type definition.
- Completion and signature help.
- Highlight usages, Find Usages across the project, rename across the project.
- Go to Implementation from a record field to its method bodies.
- A quick fix for `unknown type X`: Alt+Enter adds the `require` of the module that declares the global type.
- Reformat Code (file or selection): indentation and spacing, never moving code between lines.
- Indentation while typing: Enter indents the new line the way Reformat Code would (between braces it opens an empty line inside them; below a block's header it adds the block's missing `end`; below a `---` line it continues the doc comment), and `end`, `else`, `until` or a closing bracket typed on its own line moves back to its block.
- Debugging `.tl` and `.lua` files that run in a host application, see [Debugging](#debugging).

Architecture and rationale: [ADR 0001](docs/adr/0001-lsp-client-architecture-for-teal-plugin.md).

Language intelligence comes from the Teal server, a small LSP server written in Teal ([src/main/teal/](src/main/teal/)) on top of the `tl` compiler as a library, and shipped compiled to Lua. The plugin bundles it and runs it through [LSP4IJ](https://github.com/redhat-developer/lsp4ij). Highlighting has two layers: [vscode-teal](https://github.com/teal-language/vscode-teal)'s MIT-licensed TextMate grammar colors keywords, literals, function names and types as you type, and the Teal server's semantic highlighting then tells locals, parameters, globals, the standard library and fields apart. Both use the IDE's standard Language Defaults colors, so `.tl` files follow your color scheme the way Lua files do. The exceptions are built-in types (`string`, `integer`...) and the standard library (`ipairs`, `string.format`...): Language Defaults has a key for them but Darcula and Dark leave it unstyled, so they get their own under Settings | Editor | Color Scheme | Teal, with shipped colors.

## Prerequisites

- A Lua interpreter: Lua 5.1 to 5.5 or LuaJIT. Nothing else; LuaRocks is not needed. The plugin bundles `tl` 0.24.8, and a `tl` rock installed for your interpreter is used instead when it is at least that new, so diagnostics match the compiler you build with.
- Settings | Languages & Frameworks | Teal picks the interpreter (blank: the first on `PATH` that runs the server, trying `lua`, then versioned names like `lua5.4` and `lua54`; `.exe` on Windows) and the `tl` library (Auto, Bundled, or a `tl.lua` file, e.g. one your project vendors). The page shows what is in use, such as `Lua 5.4; tl 0.24.8 (bundled)`. On macOS and Linux a login shell is asked for `PATH` too, for an IDE launched from the Dock.
- `tlconfig.lua` at the project root is read at startup and again whenever it changes: `include_dir` and `source_dir` are where requires, go to definition on a `require` string and the quick fix look for modules; `global_env_def` loads your predefined globals.

## Debugging

The plugin attaches to a host application: a program that embeds Lua, runs your Teal code and links [emmy_core](https://github.com/EmmyLua/EmmyLuaDebugger), the EmmyLua debugger backend. The host must:

- listen for the debugger and wait for it (`tcpListen`, then `waitIDE`);
- load each `.tl` file as a chunk named after that file, as `tl.loader()` does.

A plain `lua` program can play host, given an emmy_core built for that Lua on its `package.cpath`:

```lua
local dbg = require("emmy_core")
dbg.tcpListen("127.0.0.1", 9966)
dbg.waitIDE()
require("tl").loader()
require("main") -- main.tl
```

Then:

1. Run | Edit Configurations | + | **Teal**. Host `127.0.0.1` and port `9966` by default; they must match the host's `tcpListen` (use `localhost` only for a host listening on IPv6). Source root defaults to the project root; chunk names that are relative paths are resolved against it.
2. Start the host, so it waits on its port.
3. Debug the Teal configuration. The host may also start after Debug: while nothing listens on the port, the configuration keeps trying for its **Wait for the host** (10 s by default), so a compound configuration can start both.
   Breakpoints in `.tl` and `.lua` files stop with frames, variables and stepping across both. A breakpoint on a line where no code runs (a blank line, `else`, a record body) moves to the line that does, or turns grey with the reason in its tooltip.

The first Debug downloads the debug adapter, [emmylua_dap](https://github.com/EmmyLuaLs/emmylua_dap) 0.5.0 (MIT), from its GitHub release, checks its SHA-256 and unpacks it into `<IDE system folder>/teal/emmylua_dap-0.5.0-<platform>/`, for example `emmylua_dap-0.5.0-win32-x64`. Offline, put `emmylua_dap` (`emmylua_dap.exe` on Windows) from that release into that folder by hand; the error message names both.

Limits:

- With a Lua plugin installed (EmmyLua...), the `.lua` gutter creates that plugin's own breakpoints; they reach a Teal session only with LSP4IJ 0.30.2 or newer.
- `.tl` compiled ahead of time to `.lua` is debugged as the `.lua` file, not mapped back.
- No launching of plain `lua` programs from the IDE yet: attach mode only.

## Build

The Teal server is written in Teal ([src/main/teal/](src/main/teal/), [ADR 0002](docs/adr/0002-teal-server-written-in-teal.md)) and compiled to Lua at build time by [scripts/teal-build.lua](scripts/teal-build.lua) with the `tl` vendored in [third_party/tl/](third_party/tl/). Building needs:

- A JDK 17 or newer to run Gradle (`JAVA_HOME` or `java` on `PATH`). The code compiles with a JDK 17 toolchain; Gradle uses an installed one or downloads it on the first build.
- `lua` on `PATH` (`lua.exe` on Windows).

```bash
./gradlew buildPlugin
```

Type errors and warnings in the server fail the build. `./gradlew compileTeal` checks the server alone. `./gradlew test` runs the plugin tests and the server tests; the server tests are skipped when no working `lua` is found.

## Try it in a sandboxed IDE

```bash
./gradlew runIde
```

`runIde` opens IntelliJ IDEA Community. `./gradlew runClion` opens CLion instead: version `clionVersion` from `gradle.properties`, downloaded on the first run, or an installed CLion when `tealClionPath` in `~/.gradle/gradle.properties` names its folder (`tealClionPath=C:/Program Files/JetBrains/CLion 2026.3`).

Either IDE reloads the plugin without a restart: keep it open, rebuild its sandbox (`./gradlew prepareSandbox` for `runIde`, `./gradlew prepareSandbox_runClion` for `runClion`), then switch back to the IDE window.

## Licenses

MIT, see [LICENSE](LICENSE), which also lists the vendored third-party files: the TextMate grammar and icon from vscode-teal, and `tl` ([third_party/tl/](third_party/tl/), MIT, bundled with the plugin). emmylua_dap (MIT) is not part of the plugin; it is downloaded on first Debug.
