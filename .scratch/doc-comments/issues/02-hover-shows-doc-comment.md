Type: task
Status: resolved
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

**2026-12-06: implemented** (branch `doc-comments`).
- `features.tl`: `declaration_site` (tl positions as a `Site`: absolute path, `y`, `x`, `own`) with helpers
  `site`, `field_site`, `type_site`; `definition_at` is now the site plus `workspace:location`. `own` is false only
  for the "field without a position: the record" fallback.
- One difference in definition, on purpose: a site no longer checks that its file exists (the Location still
  does), so a field whose file is missing returns nil instead of falling back to its record. Only tl's
  `stdlib.d.tl` is such a file, and its record lives there too, so the answer was nil before as well.
- Hover: type block(s), `---` (a rule, as LuaLS does it), then the doc. Checked how LSP4IJ 0.21 renders it by
  running its flexmark setup (autolink, strikethrough, tables, soft break `\n`) on real output: code block,
  `<hr />`, then paragraphs and lists as intended.
- `Workspace:tokens_of`'s `from_doc` is optional now (absolute paths don't need it).
- `TealServerTest`: 4 hover cases (doc under the signature with Doxygen rendered, on the declaration, field
  above + trailing with no leak to the next field, method call on a field declaration and on `function M.go`,
  a module that isn't open). The fallback branch has no case: no fixture reaches it with a doc around.
  72 server tests pass on Lua 5.5, 5.1 and LuaJIT; existing cases unchanged.
- Known, same as Go to Definition: a global variable declared in another file follows its type's reference,
  so `global p: Point` shows `Point`'s doc.
- Not tried in the IDE yet.
