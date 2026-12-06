THROWAWAY: which lines of a `.tl` file Lua fires line events for (ticket 08).

`probe.lua` compiles `sample.tl` the way `tl.loader()` does (lines preserved), runs it under a call + line hook,
and prints per source line `A` (in some function's `activelines`) and `F` (a line event fired). Every function in
the sample runs, so `A` is complete.

```bash
lua probe.lua ../../../../third_party/tl sample.tl
```

## Findings (2026-12-06)

Output for Lua 5.1, 5.2, 5.3, 5.5 and LuaJIT in `results.txt`. All five agree except LuaJIT, which has no events on
the field lines of a multi-line table constructor (32, 34).

- No event, ever: blank and comment-only lines; type declarations (record and enum bodies, `local type`, the
  `local record` line itself); `else`; the `end` of an `if` or loop; a closing `}`; the header line of a
  `local function` (13, 43).
- Events: statement lines, each continuation line of a multi-line expression (37, 39), `elseif` (21), `local x`
  without a value (17).
- A function's `end` line fires twice over: the implicit return when the body falls off its end (46), and the
  closure creation in the enclosing function, which Lua attributes to the `end` line (41, 46, 51 in the main
  chunk). A breakpoint on `end` therefore also stops once when the function is defined, e.g. at module load, even
  when its last statement is a `return` (41).
- `function t.method` (49) fires on its header line (the `t` lookup); `local function` does not.
