# Teal V - IntelliJ

[Teal](https://github.com/teal-language/tl) support for IntelliJ IDEA, CLion and the other IntelliJ-based IDEs, Community editions included. Type errors as you type, navigation and rename across the whole project, Reformat Code, and a debugger for Teal running inside your own application.

The only thing to install is a Lua interpreter. The `tl` compiler and the language server ship inside the plugin; no LuaRocks, no separate server.

- **The compiler's own errors.** Diagnostics come from `tl` itself, run as a library with your `tlconfig.lua`, so the editor reports what your build reports. Lex and parse errors carry `tl`'s message, and "module not found" names the folders it searched.
- **The whole project, not just open files.** Find Usages, rename, Go to Implementation and the add-require quick fix see every `.tl` file under the project, closed ones included, and unsaved edits in open ones.
- **Debugging where Teal runs.** Attach to a game engine or any other program that embeds Lua; breakpoints, stepping and variables work in the `.tl` source.
- **Your color scheme.** `.tl` files take the scheme's Language Defaults colors, like Lua files, refined by what the type checker knows: locals, parameters, globals, fields and types each get their own.

Forked from Spacylab's [teal-intellij](https://github.com/Spacylab/teal-intellij). Both plugins open `.tl` files, so uninstall that one first.

## Features

Highlighting and editing

- Syntax highlighting as you type, then semantic highlighting from the type checker: locals, parameters, globals, `<const>` locals, fields, functions and types told apart. Built-in types (`string`, `integer`...) and the standard library (`ipairs`, `string.format`...) have their own colors under Settings | Editor | Color Scheme | Teal.
- Inline diagnostics from the `tl` type checker, refreshed while you type; edits to other files, a checkout or a `tlconfig.lua` change reach them without a save.
- Completion and signature help.
- Hover with the declaration's type and doc comment: markdown, with Doxygen tags such as `@param` and `\return` rendered. The completion popup shows it too.
- Spell checking limited to comments and strings.

Navigation

- Go to Definition, also from a `require("...")` string to the module's file; Go to Type Definition.
- Go to Implementation from a record field or method call to the method bodies that implement it, in any file.
- Highlight usages; Find Usages across the project, also from a record field's declaration.
- Structure view, breadcrumbs and File Structure (Ctrl+F12): records with their fields, nested types and enum values, functions, methods and the file's variables.
- Go to Symbol and Search Everywhere find declarations in every `.tl` file of the project.

Refactoring and fixes

- Rename across the project; a new name that would change what another name means (shadowing it, or being shadowed) is refused, saying where.
- A quick fix for `unknown type X`: Alt+Enter adds the `require` of the module that declares the global type.

Formatting

- Reformat Code, for a file or a selection: indentation and spacing, never moving code between lines. Works in files with syntax errors too.
- The same indentation while typing. Enter indents the new line; between braces it opens an empty line inside them, below a block's header (`function f()`, `if a then`, `record R`...) it adds the block's missing `end`, below a `---` line it continues the doc comment. `end`, `else`, `until` or a closing bracket typed on its own line moves back to its block.

Debugging

- A **Teal** run configuration attaches to a host application running Teal and Lua under emmy_core: breakpoints, stepping and variables in `.tl` and `.lua` files. A breakpoint on a line where no code runs moves to the line that does. See [Debugging](#debugging).

## Requirements

| Dependency | Needed for | Where it comes from |
|---|---|---|
| An IntelliJ-based IDE, 2025.1 or newer | | IntelliJ IDEA (Community too), CLion, PyCharm... |
| [LSP4IJ](https://github.com/redhat-developer/lsp4ij) | All language features, debugging | JetBrains Marketplace, as a plugin dependency |
| TextMate Bundles | Syntax highlighting | Bundled with the IDE; must stay enabled |
| Lua 5.1 to 5.5, or LuaJIT | Running the Teal server | You: a distro package, LuaBinaries, Homebrew... |
| `tl` 0.24.8 or newer | Type checking | Bundled; [can be swapped](#the-tl-library) |
| [emmylua_dap](https://github.com/EmmyLuaLs/emmylua_dap) 0.5.0 | Debugging only | Downloaded on first Debug |
| [emmy_core](https://github.com/EmmyLua/EmmyLuaDebugger) | Debugging only | Linked into your host application |

## Configuration

Settings | Languages & Frameworks | Teal holds the server's two settings. Below them a status line shows what is in use right now, for example `lua5.4 at /usr/bin: Lua 5.4; tl 0.24.8 (bundled)`, or why the server can't start. Changing either restarts the server in every open project. The page also holds the debugger's [Wait for the host](#debugging).

### Lua interpreter

Runs the Teal server, nothing else. Its version needn't match the Lua your application embeds: checks follow `tl` and `tlconfig.lua`, not the interpreter.

- **Blank** (default): the first interpreter on `PATH` that can run the server. Names are tried in this order, each across the whole `PATH` before the next: `lua`, `lua5.5` down to `lua5.1`, `luajit`. On Windows only `.exe` files count, and LuaBinaries' `lua55` to `lua51` are tried too.
- **A path**: that interpreter and no other.

On macOS and Linux an IDE started from the Dock or a desktop menu doesn't see your shell's `PATH`. The plugin asks a login shell for its `PATH` and `LUA_*` variables (`LUA_PATH`, `LUA_CPATH`...) as well, so an interpreter set up in `.zshrc` or `.profile` is found.

The interpreter's `package.path` matters in one more way: a `require` not found in the project falls back to it, so the declaration files (`.d.tl`) of installed rocks resolve.

### The `tl` library

- **Auto** (default): the interpreter's own `tl` (a `tl` rock) when it is at least as new as the bundled one, else the bundled `tl` 0.24.8. Keeps diagnostics in step with a newer compiler you build with.
- **Bundled**: always the bundled `tl`, whatever is installed.
- **tl.lua file**: a `tl.lua` of your choice, e.g. one your project vendors. Refused, with a message, when older than 0.24.8: the server relies on that version's API.

### tlconfig.lua

`tlconfig.lua` at the project root is read when the server starts and again whenever it changes. The keys the plugin uses:

| Key | Effect |
|---|---|
| `include_dir` | Folders searched for required modules, first. |
| `source_dir` | Searched after `include_dir`; the project root comes last. |
| `build_dir` | Left out of the project: Find Usages, rename and the index skip it. |
| `global_env_def` | A module declaring predefined globals (your host's API, say), visible in every file without a `require`. |
| `gen_target`, `gen_compat` | Passed to the type checker as for a build. |
| `disable_warnings` | Warning tags not shown, e.g. `{ "unused" }`. |
| `warning_error` | Warning tags shown as errors. |

These folders drive requires, Go to Definition on a `require` string and the add-require quick fix alike. A typical setup:

```lua
return {
   source_dir = "src",
   include_dir = { "types" },
   build_dir = "build",
   global_env_def = "host_api", -- types/host_api.d.tl
   warning_error = { "unused" },
}
```

### Colors

Most `.tl` colors come from Settings | Editor | Color Scheme | Language Defaults, shared with Lua and every other language. Built-in types and the standard library have a Language Defaults key too, but Darcula and Dark leave it unstyled, so they get their own under Settings | Editor | Color Scheme | Teal, with shipped colors.

### When the server doesn't start

A notification says why and how to fix it, with a link to the Teal settings. The full account, every folder searched and every interpreter tried, is in LSP4IJ's Language Servers tool window, under Teal; LSP4IJ's settings for the server (tracing, for one) are at Settings | Languages & Frameworks | Language Servers.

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

1. Run | Edit Configurations | + | **Teal**.
2. Start the host, so it waits on its port.
3. Debug the Teal configuration. The host may also start after Debug: while nothing listens on the port, the configuration keeps trying for its **Wait for the host**, so a compound configuration can start both.

Breakpoints in `.tl` and `.lua` files stop with frames, variables and stepping across both. Hovering a name, or a literal such as `"north"` or `399`, shows its value and type (`{string} "north"`, `{integer} 399`); a table its address and size (`{table} table(0x0x29113c0, size = 3)`). A breakpoint on a line where no code runs (a blank line, `else`, a record body) moves to the line that does, or turns grey with the reason in its tooltip.

The run configuration's options:

| Option | Default | |
|---|---|---|
| Host | `127.0.0.1` | The address the host's `tcpListen` binds. Use `localhost` only for a host listening on IPv6: emmylua_dap resolves it to `::1`. |
| Port | `9966` | The port given to `tcpListen`; 9966 is the EmmyLua convention. |
| Source root | The project root | The folder relative chunk names resolve against, usually where the host's `package.path` starts. Absolute chunk names need none. |
| Wait for the host | Use IDE settings | How long a refused connection is retried. 0 tries once; **Until stopped** keeps trying until the session is stopped. The IDE's wait (10 s at first) is in Settings \| Languages & Frameworks \| Teal; untick **Use IDE settings** to give a host its own. |

The first Debug downloads the debug adapter, [emmylua_dap](https://github.com/EmmyLuaLs/emmylua_dap) 0.5.0 (MIT), from its GitHub release, checks its SHA-256 and unpacks it into `<IDE system folder>/teal/emmylua_dap-0.5.0-<platform>/`, for example `emmylua_dap-0.5.0-win32-x64`. Offline, put `emmylua_dap` (`emmylua_dap.exe` on Windows) from that release into that folder by hand; the error message names both.

Limits:

- With a Lua plugin installed (EmmyLua...), the `.lua` gutter creates that plugin's own breakpoints; they reach a Teal session only with LSP4IJ 0.30.2 or newer.
- `.tl` compiled ahead of time to `.lua` is debugged as the `.lua` file, not mapped back.
- No launching of plain `lua` programs from the IDE yet: attach mode only.

## How it works

Language intelligence comes from the Teal server, a small LSP server written in Teal ([src/main/teal/](src/main/teal/)) on top of the `tl` compiler as a library, and shipped compiled to Lua. The plugin bundles it and runs it through [LSP4IJ](https://github.com/redhat-developer/lsp4ij), so every feature uses the IDE's stock UI. Highlighting has two layers: [vscode-teal](https://github.com/teal-language/vscode-teal)'s MIT-licensed TextMate grammar colors keywords, literals, function names and types instantly, then the server's semantic highlighting refines it once a check finishes.

Architecture and rationale: [ADR 0001](docs/adr/0001-lsp-client-architecture-for-teal-plugin.md), [ADR 0002](docs/adr/0002-teal-server-written-in-teal.md); vocabulary in [CONTEXT.md](CONTEXT.md).

## Build

The Teal server is compiled to Lua at build time by [scripts/teal-build.lua](scripts/teal-build.lua) with the `tl` vendored in [third_party/tl/](third_party/tl/). Building needs:

- A JDK 17 or newer to run Gradle (`JAVA_HOME` or `java` on `PATH`). The code compiles with a JDK 21 toolchain (what the 2025.1 platform needs); Gradle uses an installed one or downloads it on the first build.
- `lua` on `PATH` (`lua.exe` on Windows).

```bash
./gradlew buildPlugin
```

The plugin zip lands in `build/distributions/`; install it with Settings | Plugins | ⚙ | Install Plugin from Disk. Type errors and warnings in the server fail the build. `./gradlew compileTeal` checks the server alone. `./gradlew test` runs the plugin tests and the server tests; the server tests are skipped when no working `lua` is found.

## Try it in a sandboxed IDE

```bash
./gradlew runIde
```

`runIde` opens IntelliJ IDEA Community. `./gradlew runClion` opens CLion instead: version `clionVersion` from `gradle.properties`, downloaded on the first run, or an installed CLion when `tealClionPath` in `~/.gradle/gradle.properties` names its folder (`tealClionPath=C:/Program Files/JetBrains/CLion 2026.3`).

Either IDE reloads the plugin without a restart: keep it open, rebuild its sandbox (`./gradlew prepareSandbox` for `runIde`, `./gradlew prepareSandbox_runClion` for `runClion`), then switch back to the IDE window.

## Licenses

MIT, see [LICENSE](LICENSE), which also lists the vendored third-party files: the TextMate grammar and icon from vscode-teal, and `tl` ([third_party/tl/](third_party/tl/), MIT, bundled with the plugin). emmylua_dap (MIT) is not part of the plugin; it is downloaded on first Debug.
