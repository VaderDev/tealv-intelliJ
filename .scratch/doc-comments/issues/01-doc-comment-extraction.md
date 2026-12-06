Type: task
Status: resolved

## What

New server module `src/main/teal/docs.tl`: given a file's tokens and a declaration position
(tl's 1-based `y, x`, as the declaration finder yields it), return the declaration's
**doc comment** as markdown, or nil. See [spec.md](../spec.md).

- Carrier: the first token on the declaration's line (`local`, `function`, a field name).
- Above-comments (port of tl's `get_attached_comments`): from the carrier's `comments`, the last
  run of consecutive lines ending on the line above; a long comment only alone and only when it
  ends on the line above; anything above a blank line dropped. Comments whose line holds an
  earlier token (the previous line's trailing comment) never count.
- Trailing comment: on the token after the declaration line's last token, `c.y == y`; appended
  after the above-comments (blank line between).
- Text: strip `--`/`---`/`--!` plus one space, long-comment delimiters (any `=` level), common
  indentation; lines joined with `\n`, otherwise untouched (markdown).
- Shape the module so 04 slots in: extraction yields the doc's lines, a separate render step
  turns lines into markdown (identity join until 04).

## Decisions (settled, don't re-open)

- Reads tokens only; no second parse, no tl internals.
- `docs.tl` knows nothing of LSP or the type report.
- Lua 5.1 safe: patterns and `string.gsub` only.

## Verify

`src/test/teal/docs_test.tl` (plus its case in `TealServerLuaTest`), on the probe fixture shapes:
- `local function add` with two `--` lines above -> both lines; a header comment above a blank
  line is not included.
- `local record M` with `---` on line 1 (file start) -> its doc.
- `function M.go` -> doc from the `function` token.
- record fields: `a: integer -- note` -> `a`'s doc is "note" (plus any above-comment); `b` on the
  next line does **not** get it.
- `local x = 1 -- trailing x` -> "trailing x"; the next `local y` gets nothing.
- long comment `--[[ ... ]]` and `--[==[ ... ]==]` ending on the line above -> dedented text;
  one ending two lines above -> nil.
- No comment -> nil. Comment at end of file (`$EOF$` token) never surfaces.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes (server tests actually run, not skipped).
- Existing `TealServerTest` cases unchanged.

## Comments

**2026-12-06: implemented** (branch `doc-comments`).
- `src/main/teal/docs.tl`: `docs.lines(tokens, y)`, `docs.markdown(lines)`, `docs.at(tokens, y)`. Takes the
  declaration's line only, not `y, x`: the line's first token carries the comments, so the column never mattered.
- Above-comments port tl's attach rule; comments on the previous token's last line (its trailing comment) are
  cut off. The trailing comment is the one on line `y` held by the next line's first token (`$EOF$` included).
- Markers: `^--+`, then `!` and `<`, then one space; long comments drop their brackets, text on the opening
  line keeps no indentation, the lines below are dedented together.
- Verified: `docs_test.tl` (39 checks, wired into `TealServerLuaTest`), passing on Lua 5.1, 5.2, 5.3, 5.5 and LuaJIT.
