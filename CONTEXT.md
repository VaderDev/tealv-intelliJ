# Context

Domain glossary for the Teal V - IntelliJ project: an IntelliJ-family plugin bringing [Teal](https://github.com/teal-language/tl) support to JetBrains IDEs.

## Language

**Teal**
A statically-typed superset of Lua. The language itself — not the plugin, not any tool. Source files use the `.tl` extension.

**`tl`**
The reference Teal compiler and typechecker, distributed as a LuaRocks rock (`luarocks install tl`) and as a single file, `tl.lua`, which this project vendors and bundles (the **bundled `tl`**). It is both a CLI (`tl check` typechecks a file) and a Lua library (`tl.check`, the type report). The [Teal server](#teal-server) uses the library. The CLI doesn't speak the Language Server Protocol, and its diagnostic output is plain line:col text, not machine-friendly JSON (see [teal-language/tl#441](https://github.com/teal-language/tl/issues/441), open/unresolved).

**`cyan`**
An independent Teal build-tool/project manager that depends on `tl` as a library (not a fork of `tl`). `tl`'s own README recommends it for whole-project builds instead of invoking `tl` per file.
This project no longer builds with it: `scripts/teal-build.lua` drives the vendored `tl` instead (ADR 0002 amendment).

**bundled `tl`**
The copy of `tl.lua` shipped beside the [Teal server](#teal-server), at the version the server is type-checked against. The server uses it when the user's Lua has no `tl` at least that new, or when the settings say so.
_Avoid_: "embedded tl", "default tl".

**teal-language-server**
An existing third-party Language Server Protocol implementation for Teal ([teal-language/teal-language-server](https://github.com/teal-language/teal-language-server), MIT, LuaRocks-distributed). The companion plugin used to delegate to it. It was replaced by the [Teal server](#teal-server) (see the third amendment to [ADR 0001](docs/adr/0001-lsp-client-architecture-for-teal-plugin.md)), and it is no longer a dependency.
_Avoid_: "the server" (now means the [Teal server](#teal-server)).

**Teal server**
This project's own LSP server, written in Teal on top of the `tl` library, with no other dependency. It ships inside the companion plugin as Lua compiled from that Teal source, and runs with the user's `lua` interpreter. It provides all of the plugin's language intelligence: diagnostics, hover with [doc comments](#doc-comment), go-to-definition (including [require targets](#require-target)), type definition, completion, signature help, highlight usages, Find Usages, Go to Implementation, rename, Structure view from the file's [outline](#outline) and Go to Symbol from every file's, the [missing-require quick fix](#missing-require-quick-fix), [semantic highlighting](#semantic-highlighting), Reformat Code (indentation and spacing, never moving code between lines) and the same indentation while typing, with the `end` a block lacks added on Enter, and for the debugger, where a breakpoint on a line that never runs stops instead and what a hover evaluates (`.lua` files too).
_Avoid_: "teal-language-server" (the third-party server it replaced), "the LSP" (a protocol, not a program).

**workspace**
Every `.tl` file (`.d.tl` included) under the project root, minus the `build_dir` from `tlconfig.lua` and hidden folders. Find Usages and Go to Implementation search all of it; open files count with their editor text, the rest as they are on disk.
_Avoid_: "project" (the IDE's notion, which can hold several roots), "source dir" (`source_dir` is narrower).

**project index**
The [Teal server](#teal-server)'s cached view of the [workspace](#workspace): its files, and per file the words its text has and its [outline](#outline). Built on first use, then kept current by what the client reports (document edits, watched file changes, folders moved with their files) instead of a walk per request. The [missing-require quick fix](#missing-require-quick-fix) and Find Usages ask it which files mention a name.
_Avoid_: "symbol table" (tl's, per env), "cache" alone (the `tl` env caches modules too).

**outline**
A file's declarations as a tree, read from its parse tree without a type check: types with their members (fields, nested types, enum values), functions with the functions and types their bodies declare, and the file's top-level variables. Globals count wherever declared; locals only at the file's top level. A method body (`function Player:update()`) sits beside its record, not under it. Structure view shows it; the [project index](#project-index) keeps one per file for Go to Symbol and the [missing-require quick fix](#missing-require-quick-fix).
_Avoid_: "symbols" alone (LSP's word for the wire format), "declarations" for the tree (tl's `symbols_by_file` lists declarations too, flat and per env).

**`tl` env**
The Teal server's single `tl` environment, which every open document is checked against. It holds the project's predefined globals and caches every required module as it was loaded: an open document's editor text, else the file on disk. It is rebuilt when a require it answered would now load another file or text (checked on a save, a file change the client watches, and the plugin's settle once typing pauses), when `tlconfig.lua` changes, and after a fixed number of edits.
Find Usages and rename check the files they search in a second env of their own (the scan). A rename tries its edits in a copy of an env (a recheck), which keeps every module the edits can't reach; it is refused when a name would then mean something else.

**LSP4IJ**
An existing, free/OSS JetBrains-family plugin ([redhat-developer/lsp4ij](https://github.com/redhat-developer/lsp4ij)) that lets any IntelliJ-platform IDE — including Community Edition — act as a generic LSP client. All IDE-side UX for the [Teal server](#teal-server)'s features is LSP4IJ's stock UX. An external dependency, not this project's own code.

**companion plugin**
This project's actual deliverable: an IntelliJ plugin that registers `.tl` files, bundles the [TextMate route](#textmate-route) as the base highlighting layer, and bundles and launches the [Teal server](#teal-server) through LSP4IJ. It has no custom PSI, lexer or parser. All language intelligence lives in the Teal server, as LSP answers.
_Avoid_: "the plugin" (ambiguous — could misread as the rejected native-PSI shape), "the IntelliJ plugin."

**LSP-client architecture**
The locked architectural shape of the companion plugin — see [ADR 0001](docs/adr/0001-lsp-client-architecture-for-teal-plugin.md). Contrast with the rejected native-PSI architecture.

**native-PSI architecture** *(rejected — out of scope, see the map's Out of scope section and [ADR 0001](docs/adr/0001-lsp-client-architecture-for-teal-plugin.md))*
The alternative shape considered and ruled out: a plugin implementing its own JFlex lexer, Grammar-Kit PSI/parser, and annotator, independent of any LSP server. Kept here only so the term is recognizable if it resurfaces; it is not being built.

**TextMate route**
The instant, text-only layer of `.tl` highlighting: `vscode-teal`'s MIT-licensed grammar (`syntaxes/teal.tmLanguage.json`) run by IntelliJ's bundled TextMate support. It colors whatever can be told from text alone (keywords, literals, comments, declared function names, field access, type annotations). [Semantic highlighting](#semantic-highlighting) refines it.
_Avoid_: "the grammar" alone (ambiguous with Teal's own language grammar).

**semantic highlighting**
The scope-aware layer of `.tl` highlighting: the [Teal server](#teal-server) classifies each identifier from `tl`'s view of the code (local, parameter, global, field, function, type), and LSP4IJ colors it with the IDE's standard Language Defaults keys, so `.tl` files follow the user's color scheme exactly like Lua files do. It arrives after a check, layered over the [TextMate route](#textmate-route).
_Avoid_: "semantic tokens" for the feature (that's the LSP wire format).

**MVP surface**
The feature set that delivers real daily-use value for the locked LSP-client architecture: `.tl` file-type association, syntax highlighting (via the TextMate route), inline diagnostics, hover, and go-to-definition. Distinct from a **publishable release** (JetBrains Marketplace-ready — polish, docs, versioning), which is an eventual goal but explicitly out of scope for the MVP surface.

**LSP proxy** *(retired)*
The companion plugin's former man-in-the-middle between LSP4IJ and teal-language-server. It answered the requests that server lacked (references, code actions, require targets). Its features moved into the [Teal server](#teal-server), and it was deleted (see the third amendment to [ADR 0001](docs/adr/0001-lsp-client-architecture-for-teal-plugin.md)).
_Avoid_: "references proxy" (its original name).

**require**
Teal's only way to bring another module into scope; Teal has no `import` statement. A **bare require** (`require("src.entities.player")`, result unassigned) is loaded only for its side effect of declaring **global** types and values.
_Avoid_: "import" when precision matters (acceptable in casual UI wording).

**module name**
The dotted string passed to `require`, derived from a `.tl` file's path relative to the first module folder holding it: `tlconfig.lua`'s `include_dir` entries, then `source_dir`, then the workspace root, tl's own order (`src/entities/player.tl` → `src.entities.player`).

**require target**
The file a **require**'s module name resolves to, found as `tl` finds it: the module folders, then the interpreter's `package.path` (so an installed rock's file too). Go-to-definition on the require's string literal opens it. A module with no such file (the standard library, a native module) has nothing to open.
_Avoid_: "import target," "module file" (ambiguous with any `.tl` file).

**missing-require quick fix**
The Alt+Enter fix offered on an `unknown type X` diagnostic: it adds a bare require of each module that declares a global `X`. It does not handle local, module-returned types; bringing those into scope would mean rewriting the usage, not just adding a require.
_Avoid_: "auto-import" (suggests IDE-wide import management that doesn't exist here).

**field declaration**
A record's typed entry, written inside the record body: `replyStrokes: function(self, text: string): integer`. For a function-typed field it declares the signature only; Go to Definition on any use of the field lands on its name here.
_Avoid_: "implementation" (that's the method body), "prototype".

**method body**
The code that gives a function-typed field its behavior, written outside the record: `function Session:replyStrokes(...)`, `function Session.new(...)`, or an assignment like `love.mousepressed = function(...) end`. Usually one per field, though a field can be given several (`love.mousepressed = function` assigned in two places); Go to Implementation leads to them, and Find Usages lists them alongside the calls.
_Avoid_: "implementation" alone (clashes with IntelliJ's Go to Implementation and Gradle's `implementation`), "definition" (that's the field declaration).

**doc comment**
The comments documenting a declaration: those directly above its line (consecutive line comments, or one long comment `--[[ ]]`; a blank line cuts them off), then the one trailing that line (`x: number -- grows right`). Any comment spelling counts (`--`, `---`, `--!`). Its text is markdown, with Doxygen-style commands (`@param x ...`, `\return ...`, `\c word`) rendered. Hover shows it under the type, and the completion popup beside the item; both read it where Go to Definition lands.
_Avoid_: "docstring" (Python's, a string value), "LDoc comment" (LDoc's own `---` dialect, not what is parsed).

**host application**
A program that embeds Lua and runs Teal in it, e.g. a C++ app with its own module loader that compiles `.tl` files with the `tl` library at load time. Debugging attaches to it: the host links [emmy_core](#emmy_core), listens on a TCP port (9966 by convention) and waits for the debugger.
_Avoid_: "game" or "engine" (one kind of host), "debuggee" (also covers plain `lua` programs, not supported yet).

**emmy_core**
The EmmyLua debugger backend ([EmmyLuaDebugger](https://github.com/EmmyLua/EmmyLuaDebugger)), a native library that lives inside the program being debugged. It matches breakpoints to chunk names by path suffix, so a chunk named after its `.tl` file is debugged as that file. The companion plugin neither ships nor loads it; the [host application](#host-application) does.

**debug adapter**
The process between LSP4IJ's DAP client and [emmy_core](#emmy_core): [emmylua_dap](https://github.com/EmmyLuaLs/emmylua_dap), downloaded by the companion plugin on first use at a pinned version. A **Teal** run configuration starts it and points it at the host's address and port.
_Avoid_: "debugger" alone (could be emmy_core, the adapter or the IDE's UI).
