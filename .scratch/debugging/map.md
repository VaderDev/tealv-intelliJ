Label: wayfinder:map
Status: charting

## Destination

Stopping on a line of a `.tl` file in the debugger, the way `.lua` files already work, without IntelliJ-native
debugger code (ADR 0001). Either a documented setup the user follows, or a thin registration shipped by the
companion plugin.

## Notes

- Glossary in [CONTEXT.md](../../CONTEXT.md) (**companion plugin**, **LSP4IJ**, **TextMate route**). Architecture in
  [ADR 0001](../../docs/adr/0001-lsp-client-architecture-for-teal-plugin.md).
- Symptom (user report): the gutter accepts breakpoints in `.lua`, refuses them in `.tl`; IntelliJ or CLion with a Lua
  debugger plugin (EmmyLua, EmmyLua2 or Luanalysis).
- `.tl` has no `FileType`/`Language` of its own here: TextMate bundle plus LSP4IJ `fileNamePatternMapping`.
- No IDE, `lua` or `tl` in the agent sandbox: claims so far come from reading source, not running it.

## Decisions so far

- [Breakpoints in .tl files](issues/01-breakpoints-in-tl-files.md): the Lua plugins' breakpoint types accept only
  their own Lua file type, and the platform hands breakpoints to a debug process by exact type class, so neither a
  breakpoint type of our own nor an upstream EmmyLua change is a good route. The runtime already cooperates. tl names
  chunks after the `.tl` file (`tl.loader()`, `tl run`) and keeps lines in place. emmy_core matches breakpoints by
  path suffix and line, whatever the file type. Recommended: LSP4IJ's DAP client with emmylua_dap, mapped to `*.tl`
  and with `".tl"` in `ext`. Probe it as a plain run configuration first, then maybe ship it as a `debugAdapterServer`
  registration.

## Not yet specified

- The probe itself: does a DAP run configuration (EmmyLua template, `*.tl` mapping, `"ext": [".tl", ".lua"]`) stop
  on a `.tl` breakpoint, under `tl.loader()` and with compiled output?
- If it does: ship a `debugAdapterServer` from the companion plugin, or document the setup only? Either way, an ADR
  0001 amendment line for the new scope.

## Out of scope

- A Teal `XDebugProcess` of our own, and any breakpoint type delegating to EmmyLua internals (see the ticket).
