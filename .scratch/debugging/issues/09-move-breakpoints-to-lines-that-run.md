Type: task
Status: resolved

## What

Make a breakpoint on a line that never runs stop where it should, as decided in
[08](08-breakpoints-on-lines-without-code.md) (its Answer is the rule; facts and the line-events probe there too).
Nothing downstream moves a line: emmylua_dap passes it through, emmy_core matches it exactly.

**Teal server: `teal/breakpointLines`.** A custom request, its own module (say `breakpoints.tl`).
- Params: `uri`, `text` (the file's text as the editor has it), `lines` (1-based, the order of the DAP request).
- Result: one entry per input line, same order: `{ line = n }` where it runs (`n` may equal the input), or
  `{ message = "..." }` for a grey one ("type declaration, no code runs here", "no code runs in this block",
  "line N already has a breakpoint"). `null` when tl can't parse the text: the client then sends everything unmoved.
- The text comes with the request: `.lua` files are no documents of this server, and unsaved edits must match the
  gutter. Parse only (`tl.parse`), no type check; `.lua` goes through the same parser.
- The whole rule lives here, collisions included (a DAP request carries all breakpoints of one source): lines that
  run, per block, from the AST; then 08's rows: next line in the block, else the block's last, else grey; inside a
  multi-line statement -> its first line; type declarations grey; `else` -> first line of its branch; block `end` /
  `until` -> next statement after the compound statement; `local function` header -> first line of the body; a blank
  or comment line above a function definition -> that definition's `end`; `function t.m` headers and function `end`s
  stay; collisions: a breakpoint placed on the line wins, else the nearest moved one, the rest grey.

**Plugin: the wire.** `TealDebugAdapterDescriptor.HostClient` overrides `createLauncher(wrapper, in, out, pool)` and
adds its own `MessageConsumer` wrapper around LSP4IJ's:
- Outgoing `setBreakpoints`: ask the server for `source.path`'s lines (document text if the file is open, else the
  file on disk); rewrite `breakpoints[i].line` and `lines`; leave grey ones out of what reaches emmylua_dap.
- Incoming response to that request id: expand back to the original order and count; moved ones carry the moved
  `line`, grey ones `verified: false` with the message.
- Any failure (server not running and not startable, timeout, `null` result, unexpected shape): send as is, log once.
- Reaching the server: LSP4IJ's `LanguageServerManager` with `TealLanguageServerFactory.SERVER_ID`, and a server
  interface with the custom method (`LanguageServerFactory.getServerInterface()`, `@JsonRequest`); check both exist in
  0.21.0. Start the server if it isn't running (a `.lua`-only session opens no `.tl` file).
- Threading: find which thread runs the outgoing consumer (LSP4IJ's breakpoint handler, maybe the EDT). Never block
  the EDT on the server; bounded wait (about 2 s) everywhere else. If the consumer can't wait, hold the request and
  send it from the server's answer instead.

## Decisions (settled, don't re-open)

- 08's Answer, all of it.
- Rule in the server, Kotlin keeps no Teal knowledge (CLAUDE.md: language intelligence lives in the server).
- The server can't know the host's Lua: table-constructor field lines count as not running (LuaJIT fires none, PUC
  Lua fires them), so they move to the statement's first line, which fires everywhere.
- Reported back through the DAP response's `line`: LSP4IJ 0.30.2 matches stops to it; 0.21.0 stops there too, shows
  the breakpoint unverified. No console message for a move.

## Verify

- Lua-level unit test `src/test/teal/breakpoints_test.tl` (+ a case in `TealServerLuaTest`) on a fixture made from the
  probe's `sample.tl`: every row of 08's rule with its line numbers (15 -> 17, 20 -> 19, 29 -> 28, 40 -> 38, 33 -> 31,
  35 -> 31, 2 grey, 23 -> 24, 25 -> 27, 30 -> 31, 13 -> 14, 42 -> 46, 49 and 46 stay, a line that runs stays), an empty
  block, collisions, a `.lua` text, a parse error.
- Cross-check on the fixture: every line the server says runs is in Lua's `activelines` (probe method), and every
  `activelines` line counts as running, except table-constructor fields (decided above). Run on `lua` 5.1, 5.2,
  5.3, 5.5 and LuaJIT (a `lua` symlink first on PATH, as in TODO's working notes).
- `TealServerTest`: the request over stdio, one `.tl` and one `.lua` text, plus `null` for a broken one.
- Kotlin unit test of the rewrite on captured DAP messages: moved, grey, unchanged, collision, server unavailable,
  response mapped by request id while other messages pass through.
- User, CLion, reference host (`hello --debug`), with the LSP4IJ version noted: breakpoints on a blank line between
  statements, at the end of a branch and of a loop body, in a record body, on `else`, on an `if`'s `end`, on a
  `local function` header, above a function; once in `hello-teal.tl` or `shop/cart.tl` and once in `pricing.lua`.
  Each stops where the table says, or is grey with its reason in the tooltip.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean.
- Existing `TealServerTest` cases unchanged unless justified in Comments.

## Comments

**2026-12-06: implemented; waiting for the CLion check (Verify, last item).**
- Server: `breakpoints.tl` (`breakpoints.place(text, path, lines, env?)`), request `teal/breakpointLines` in
  `server.tl`, params record in `lsp.tl`. Blocks and statements from `tl.lex` + `tl.parse_program` (`.lua` paths
  parse with `parse_lang` "lua"); each line gets its innermost block and statement; 08's rows applied from there,
  collisions last. `null` on lex or parse errors.
- Plugin: `server/TealLanguageServer.kt` (the `@JsonRequest` interface, returned by the factory's
  `getServerInterface()`), `debug/BreakpointMover.kt` (the wire rewrite, any placer), `debug/TealServerPlacer.kt`
  (document text via `FileDocumentManager`, else the file on disk; `LanguageServerManager.getLanguageServer`, which
  starts the server when none runs). `HostClient.createLauncher` wraps both directions. The mover never blocks:
  a `setBreakpoints` is held until the server answers (2 s at most) and every later message queues behind it, so
  `configurationDone` can't overtake breakpoints. LSP4IJ's own arguments object is left alone (it matches the
  response against it); the wire gets a copy.
- Deviations from 08, all from facts found while building (a line that fires is never moved, Q5, wins):
  - **Type declarations are not always grey.** tl emits `local Cart = {}` on the header line of a record (or
    `local type`) used as a value, and that line fires on every Lua (probed). Only tl's check knows (`elide_type`), so
    the server type-checks a second parse in the workspace env and lets those header lines stay; body lines stay grey.
    Without an env (unit test) all type declarations are grey.
  - **A line holding only a variable counts as not running**: Lua loads a local where it's used, so in `c` /
    `:bump(2)` over two lines only the second fires (all Luas). A breakpoint there moves to the statement's first line
    that runs. Same for a lone argument line (`total,` in a multi-line call), which PUC Lua does fire: moved one line
    up, still hit.
  - **`until <cond>` runs** (it fires on every Lua), where the ticket's row sent it past the loop.
  - **Blank line above `function t.m`** goes to the header (it fires once, at definition), not the `end`; that is
    the "only at definition" the user asked for in Q9. `local function` still gets its `end`.
  - Header of a `local function` with an empty body: grey, "no code runs in this block" (Q5's empty-block rule).
- Known gaps, left: a multi-line `until` condition comes out of tl's codegen one line low (tl emits `until` at the
  condition's last line), so the server's lines are off there; Lua 5.5 fires a for-in loop's `end` and LuaJIT the
  `repeat` line, both counted as not running (moved into the loop, still hit).
- Verified, Linux: `breakpoints_test.tl` (every row above plus collisions, `.lua`, a parse error) and its
  cross-check against `activelines` on 5.1, 5.2, 5.3, 5.5 and LuaJIT: every line the server keeps has code on that
  Lua; every line with code it moves is in the test's list of the cases above. `TealServerTest` (3 cases),
  `TealServerConnectionProviderTest` (the Kotlin interface against the real server, through lsp4j as LSP4IJ builds
  it), `BreakpointMoverTest` (8, one over a real `DSPLauncher` pipe pair: typed messages confirmed). Full
  `./gradlew compileTeal test buildPlugin` green; server tests also on 5.1, 5.2, 5.3, LuaJIT.
- **Not verified**: anything in the IDE. Which thread LSP4IJ sends `setBreakpoints` from wasn't checked (the mover
  doesn't care); the 2 s bound with a server started cold on Windows; LSP4IJ 0.21.0 showing moved breakpoints
  unverified (expected, per 08's facts). Windows untested.

**2026-12-06: Windows run (user, Lua 5.4) failed the cross-check on line 1; fixed in the test.**
- Lua 5.4.0 to 5.4.3 list a vararg function's VARARGPREP instruction in `activelines` (5.4.4 added the skip in
  `collectvalidlines`, compared in both sources); for the main chunk that is line 1, where no line event fires. The
  test now detects it (an empty first line reported active) and drops line 1. Not run on a 5.4.0-5.4.3 here: building
  one in the container was refused; passes on 5.1, 5.2, 5.3, 5.5, LuaJIT.
- The wire copy no longer carries DAP's deprecated `lines` (LSP4IJ fills it; `breakpoints` supersedes it), which also
  removes the deprecation warnings.


**2026-12-06: Verify done (user).** Windows `./gradlew clean test buildPlugin` green with Lua 5.4 after the fix above;
in CLion breakpoints move as expected. LSP4IJ version not noted. Still unverified: a Lua 5.4.0-5.4.3 run of the
cross-check (unknown which 5.4 the Windows run used).
