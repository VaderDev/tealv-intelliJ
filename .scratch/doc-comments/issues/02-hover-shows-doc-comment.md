Type: task
Status: ready-for-agent
Blocked by: 01

## What

Hover appends the declaration's doc comment under the type block. See [spec.md](../spec.md).

- `features.tl`: extract from `definition_at` a lookup returning tl positions
  (`file, y, x, own`), `own` false only for the "field with no position of its own: go to the
  record" fallback. `definition_at` becomes that lookup + `workspace:location`; Go to Definition
  behavior unchanged. Ticket 03 reuses it for completion candidates, which have a name but no
  token: shape it around (name, owner type for members, scope position), with the token-based
  entry a thin layer on top.
- `features.hover`: same lookup on the hovered token; when `own`, `docs` on
  `workspace:tokens_of(file, doc)`; markdown = existing block(s) + blank line + doc.
- `CONTEXT.md`: add **doc comment** (the definition in the spec) in the same commit.

## Decisions (settled, don't re-open)

- The doc follows the symbol, not its type: hovering `p` in `local p: Point` shows `p`'s doc,
  not `Point`'s.
- Function overloads (poly): one doc, the declaration the lookup finds.
- No doc -> hover text identical to today.

## Verify

`TealServerTest` (new cases, small fixtures):
- use of a `local function` with a doc -> signature block, then the doc text.
- method call `obj:go()` on `function M.go` / a record field `go: function(...)` with a doc.
- record field `p.x` with an above-comment; a field with only a trailing comment shows it, and
  the field on the next line does not get it.
- symbol from a required module in another (unopened) file -> its doc (exercises `tokens_of`
  from disk).
- hover on the declaration itself -> doc shown.
- field with no declaration of its own (fallback branch) -> no doc.

IDE (user, Windows/CLion): hover and Ctrl+Q on a commented function in a real project; check
the markdown rendering of `` `code` ``, lists and a long comment.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes (server tests actually run, not skipped).
- Existing `TealServerTest` cases unchanged, Go to Definition cases included.

## Comments
