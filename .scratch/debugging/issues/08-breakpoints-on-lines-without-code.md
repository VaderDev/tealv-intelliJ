Type: grilling
Status: needs-triage

## Question

A breakpoint on a blank line inside a function is never hit (user's CLion run of ticket 04, item 13). The user wants
this fixed. How?

### Why it happens

emmy_core stops when Lua fires a line event whose line equals a breakpoint's line (`FindBreakPoint`: line equality
plus file suffix match). Lua fires line events only for lines that hold code, so a blank line, a comment-only line,
and in Teal also type-only lines (`local type`, record and enum bodies), never fire. emmylua_dap passes lines through
unchanged. Inferred, not checked: VS Code with the EmmyLua extension behaves the same; worth one try on the
reference host to know what the user is used to.

### Options

- **A. Move the breakpoint to the next line with code** before `setBreakpoints`, the usual DAP behavior (VS Code
  shows a moved breakpoint at its real line). Needs:
  - which lines hold code. Lexical (skip blank and comment-only lines) covers the reported case; it's wrong at a
    function's edge (a blank line after `end` would move onto the next `function` line, which fires when the function
    is defined, not when it runs). Exact: lines Lua has line events for (`debug.getinfo(f, "L").activelines`), only
    reachable for nested functions by running or by reading bytecode. Middle: tl's AST in the Teal server (statement
    lines, function `end` lines), offered through a custom request.
  - a hook: the descriptor's breakpoint handler (`createBreakpointHandler`, check it exists in 0.21.0) rewriting
    lines; and how LSP4IJ shows a breakpoint whose adapter-side line differs (0.30.x `findBreakpoint` mentions
    adapters moving breakpoints; 0.21.0 may not).
- **B. Refuse breakpoints on such lines in the gutter.** `DAPBreakpointType.canPutAt` is LSP4IJ's and file-based; a
  per-line check would need our own breakpoint type, rejected in ticket 01. Probably out.
- **C. Mark them unverified** (grey) without moving: honest, but doesn't make them hit.

### To decide

A, B or C; for A, which code-line source (lexical, server AST, bytecode) and whether `.lua` files get the same
treatment (no Teal server knowledge there unless the server checks Lua too, see the map's Lua question).
