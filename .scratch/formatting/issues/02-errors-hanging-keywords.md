Type: task
Status: resolved

## What

User reports after the first round (2026-12-06): Reformat Code does nothing while the file has a syntax error;
`cart:add("cheese",\n399, 5)` gets one level instead of two; one space around `in`, `as`, `do`, `then` and after
`local` and `return`; then `if (a)`, `while (x)` and the other control structures too. Rules in [spec.md](../spec.md) (Syntax errors, Hanging brackets, the keyword rule).

## Decisions (settled, don't re-open)

- Per top-level statement, not tl's error recovery: tried both on scratch copies first. Recovery handles a bad
  token inside a closed statement, but an unclosed `(`, `{` or block (the usual state while typing) nests or
  misindents the rest of the file. Pieces never format on a guess.
- The recovered tree only finds where a piece ends (its depth), so each start costs one parse.

## Verify

- `format_test.tl`: hanging brackets (call, table, parameter list, `if f(a,\n b) then`, a block opened mid-line),
  keyword spacing, and the syntax-error cases (broken statement between good ones, missing `end`, unclosed bracket,
  column-1 inner lines, a text with nothing parseable).
- `TealServerTest`: a broken text formats the statements around the error (was: null).
- Real code: sources format to themselves; `tl.tl` with one `end` removed formats like the intact file.

## Acceptance (every issue)

`./gradlew test buildPlugin` passes; existing TealServerTest cases unchanged.

## Comments

**2026-12-06: implemented.** `format.tl`: `format_complete` (the old whole-text formatter) and `format_pieces`
behind `format.text`, which no longer returns nil; `parse` shared by both; `Open.hanging`/`inner` replace the
`statement_level` bookkeeping (a `then`/`do` opens at the lower of its line's level and the enclosing block's).
`server.tl` drops its null branch. Hanging-bracket lines in `json.tl`, `tl_select.tl` and four test files
reformatted (+2). `tl.tl` intact 0.51 s, with a missing `end` 0.54 s; `features.tl` with an unclosed `{` 0.05 s.
- **Not verified**: anything in the IDE.

**2026-12-06: committed.** User: count the IDE testing as passed, they report back if anything breaks.
