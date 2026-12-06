Type: grilling
Status: resolved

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

## Facts (2026-12-06, from source and a probe)

- **Nobody downstream moves a line.** emmylua_dap 0.5.0 (`set_breakpoint_request.rs`) answers every breakpoint
  `verified: true` at the requested line, keyed by `(path, line)` (a second breakpoint on one line replaces the
  first); emmy_core 1.9.2 (`Debugger::FindBreakPoint`) stops only on an exact line match plus chunk-name suffix.
- **Which lines fire**: [line-events probe](../prototypes/line-events/README.md). Same on Lua 5.1 to 5.5 and LuaJIT
  (bar table-constructor field lines on LuaJIT). No event on blank, comment, type-declaration, `else`, block `end`,
  `}` and `local function` header lines. A function's `end` fires on fall-through return and also at closure
  creation, so a breakpoint there stops once when the function is defined.
- **LSP4IJ, a moved line**: 0.21.0 matches the response to the IDE breakpoint by `(source, line)`; a moved line
  matches nothing, so the breakpoint is never marked verified, and a stop on the moved line is a plain pause. 0.30.2
  records the adapter's line per session (`setBreakpointLine`, citing debugpy moving blank-line breakpoints) and
  matches a stop on the moved line to the breakpoint. The gutter icon stays on the line the user clicked.
- **B is out**: `DAPBreakpointType.canPutAt` is LSP4IJ's; 0.30.2 uses `breakpointLocations` only for inline
  variants (`computeVariantsAsync`), never to refuse a line.
- **Hooks**: `DAPClient.createLauncher(wrapper, in, out, threadPool)` is protected with the same signature in 0.21.0
  and 0.30.2; the descriptor's `HostClient` already subclasses `DAPClient`, so it can rewrite `setBreakpoints`
  requests and responses on the wire. The alternative, `createBreakpointHandler` with an own handler, means
  overriding `doSendBreakpoints`, whose internals differ completely between 0.21.0 and 0.30.2.
- The plugin has no path yet to send a custom request to the Teal server from Kotlin.

## Answer

Move, by a rule the Teal server applies from tl's AST; grey where no line fits. Built in
[09](09-move-breakpoints-to-lines-that-run.md). Decided in three rounds:

Round 1 (user, 2026-12-06, all as recommended):
1. **A with C as fallback**: move a breakpoint to a line that runs; where there is no sensible target, mark it
   unverified with a reason. B is out (facts above).
2. **Code lines from the Teal server, by tl's AST**: a custom request answers per line whether it runs and in which
   function. A test holds the rule against Lua's own `activelines` on 5.1 to 5.5 and LuaJIT.
3. **`.lua` too**, parsed by tl without a type check; a file tl can't parse keeps its breakpoints unmoved.
4. **On the wire**: `HostClient` rewrites `setBreakpoints` lines and reports the moved line in the response
   (LSP4IJ 0.30.2 matches stops to it; 0.21.0 still stops, unverified).

Round 2 (user, 2026-12-06, all as recommended). Line numbers from the probe's `sample.tl`. A line that fires is never
moved (multi-line expressions already hit on every line, ticket 04 item 14).
5. **Blank and comment lines**: forward to the next line that runs in the same block; with none, backward to the
   block's last line that runs; a block that runs nothing: grey. 15 -> 17, 20 -> 19 (stays in its branch), 29 -> 28
   (every pass), 40 -> 38 (inside the function, never at load).
6. **Inside a statement**: a line of a multi-line statement that never fires (33, 35, LuaJIT's field lines) -> the
   statement's first line. Type declarations (record, enum, `local type`): grey, "type declaration, no code runs here".
7. **Structural lines**: `else` -> first line of its branch (23 -> 24); block `end` and `until` -> next statement after
   the compound statement (25 -> 27, 30 -> 31), else Q5's backward rule in the enclosing block; `local function`
   header -> first line of the body (13 -> 14); `function t.m` header (fires at definition) and a function's `end` stay.
8. **Collisions**: a breakpoint placed on the line wins, else the nearest moved one; the rest grey, "line N already
   has a breakpoint".
Defaults taken: lines from the editor's text (match the gutter before a save); a server that can't answer leaves
the breakpoints unmoved.

Round 3 (user, 2026-12-06):
10. **No report of a move**: LSP4IJ 0.30.2 shows the breakpoint hit and the execution line where it stopped; grey
    breakpoints carry their reason in the tooltip.
9. **Blank or comment line above a function definition** (user's choice over composing the rules): the definition,
   i.e. the function's `end` line, where the enclosing code creates the closure (42 -> 46). Stops when the function
   is defined, and also on each exit of a function that runs off its end (no final `return`): emmy_core matches file
   and line only, both events share the line. User: "I would want it to only stop at definition". Idea, untested: a
   hidden condition telling the defining frame from the function's own (emmy_core evaluates conditions in the
   stopped frame); it would have to combine with the user's own condition. Not part of this ticket.
