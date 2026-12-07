Type: task
Status: needs-triage

## What

Pressing Enter at the end of a line that is just `---` (as typed, optionally indented), directly
above a function declaration, writes a Doxygen skeleton for that function. See [spec.md](../spec.md).

```
---<Enter>
function foo(address: string, port: integer): boolean
```

becomes

```
---
--- @param address
--- @param port
--- @return
function foo(address: string, port: integer): boolean
```

(User request, 2026-12-06.)

## Proposed approach

- Server-side, like every other language feature (ADR 0001): `documentOnTypeFormattingProvider` with
  `firstTriggerCharacter = "\n"`, handled in the server. LSP4IJ 0.21 has
  `LSPServerSideOnTypeFormattingEnterHandler`, so no Kotlin Enter handler should be needed.
- The function on the next line: the shapes `docs.tl` already reads (`local function f`, `function M.f`,
  `function M:f` without `self`, `global function`, and a record field `f: function(a: T): R` with
  names). Parameter names from `lookup.param_names`; `...` as `@param ...`. `@return` only when the
  function has returns (one line per return value?).
- Only when the `---` line is the whole comment so far and nothing documents the function yet; a
  second Enter in an existing doc block does nothing special.

## Open questions

- Caret: on-type formatting returns text edits only. Where does the caret end up after the skeleton
  is inserted (ideally after the first `--- `, to write the summary)? Prototype in the IDE before
  building; if LSP4IJ leaves it somewhere awkward, the fallback is a completion item offered on
  `---` with a snippet (LuaLS's approach), which places the caret with tab stops.
- Skeleton shape: a blank `--- ` summary line first? `@return` per return value, or one?
- Related: Enter below a `---` line continues the doc comment with `--- ` (done 2026-12-07, `format.on_type`,
  server side). The skeleton builds on it: the same Enter, when the `---` line is alone above a function.
- Caret: LSP4IJ puts the caret at the end of an edit covering it (comment continuation relies on that); a
  multi-line skeleton inserted at the caret leaves it after the last line, so the summary line needs the
  caret placed otherwise.

## Verify

- `TealServerTest`: on-type formatting at `---` + newline above each function shape returns the
  skeleton edit; nothing above a non-function, nothing in an existing doc block, nothing for a `---`
  with text after it.
- IDE (user): the example above, plus a method `function M:f(a)` (no `@param self`).

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes (server tests actually run, not skipped).
- Existing `TealServerTest` cases unchanged.

## Comments
