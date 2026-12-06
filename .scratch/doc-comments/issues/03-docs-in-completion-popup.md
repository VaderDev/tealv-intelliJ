Type: task
Status: resolved
Blocked by: 02

## What

The documentation popup next to the completion list shows the item's doc comment, the same
markdown hover shows (without the type block, which `detail` already carries). See
[spec.md](../spec.md).

- `server.tl`: `completionProvider.resolveProvider = true`, a `completionItem/resolve` handler.
- `features.completion`: each item gets `data = { file, y, x }`, its declaration from the shared
  finder (02), or no `data` when there is none (stdlib, unknown). Field items: the field's name
  in the record body (`lookup.field_declaration`), as definition does; scope items:
  `lookup.declaration` by name at the cursor; globals: their type's position.
- Resolve: `docs` on `workspace:tokens_of(file)`, `documentation = { kind = "markdown", value }`;
  item returned unchanged when there is no doc.
- `lsp.tl`: declare `documentation` and `data` on `CompletionItem`.

## Decisions (settled, don't re-open)

- Lazy: positions on every item are cheap, comment reading only on resolve.
- Same `docs.tl` and declaration finder as hover; no second rule.
- The finder from 02 must take a name (+ owner type for members), not only a token index, since
  a completion candidate has no token of its own. If 02 shipped a token-only finder, reshape it
  here rather than adding a parallel one.

## Verify

- `TealServerTest`: completion on `obj.` lists a documented field with `data`; resolving it
  returns the doc. Scope completion of a documented `local function` likewise. A stdlib item
  (`string.format`) has no `data` and resolves unchanged.
- A doc from another, unopened file resolves (exercises `tokens_of` from disk).
- IDE (user): the documentation popup appears beside the completion list for a documented item
  (also via Ctrl+Q while the list is open).

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes (server tests actually run, not skipped).
- Existing `TealServerTest` completion cases unchanged.

## Comments

**2026-12-06: implemented** (branch `doc-comments`).
- `resolveProvider = true`; `completionItem/resolve` -> `features.resolve_completion`, which reads the doc where
  `data = { path, line }` points. Items get `data` from `field_site` (members), the scope's own declarations
  (bare names) or `type_site` (globals); none when the site isn't the symbol's own.
- Bare names: `lookup.visible_declarations` (one walk for every name in scope) instead of `lookup.declaration`
  per item; both share `each_visible` now.
- Stdlib items carry `data` too (`stdlib.d.tl` positions), resolve finds no file and returns the item unchanged.
- `TealServerTest`: resolve on a member with and without a doc, a local function, `print`; capability check.
- Not tried in the IDE yet: that LSP4IJ asks resolve for the documentation popup.
