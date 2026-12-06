Type: task
Status: needs-triage

## What

Doxygen commands in a doc comment (`@param`, `@return`, `\c`...) are colored the way other languages
color doc tags, instead of plain comment color. See [spec.md](../spec.md). (User request, 2026-12-06.)

## Proposed approach

Semantic tokens from the server, not the TextMate grammar:

- The server knows which comments are doc comments (attached to a declaration) and which commands
  it renders (`docs.tl`'s BLOCK and INLINE tables), so only real tags light up: not `@` in an email,
  not a tag in a comment that documents nothing. The grammar can't tell those apart.
- `semantic.tl`: new tokens inside doc comments, e.g. type `keyword` + a new `documentation` modifier
  for the command (`@param`), `parameter` + `documentation` for the name after `@param` / `@tparam`.
- `TealSemanticTokensColorsProvider`: map them to the platform's `DOC_COMMENT_TAG` and
  `DOC_COMMENT_TAG_VALUE` (Language Defaults), so every color scheme already has a color for them.
- `docs.tl` works on stripped text lines today; it needs to keep each line's source column (marker
  length) so tags map back to positions. One token per line (no multi-line tokens).

## Open questions

- Also color the whole doc comment as `DOC_COMMENT` (like `/** */` elsewhere), different from a plain
  comment? Needs a `comment` token per line with the `documentation` modifier; check that LSP4IJ lets
  semantic tokens override the TextMate comment color.
- Fallback if semantic tokens can't color inside a TextMate comment: a grammar rule in `short-comment`
  and `long-comment` (vendored vscode-teal, row in `CHANGES-vscode-teal.md`); check which IntelliJ
  key its scope maps to.

## Verify

- `TealServerTest` semantic cases: `--- @param x text` above a function gives a tag token at the
  `@param` column and a value token at `x`; `-- mail a@b.c` gives none; a tag in a comment above a
  blank line (documents nothing) gives none.
- Color Scheme | Teal preview text shows a doc comment with tags (its `HighlightsExtractor` test).
- IDE (user): Darcula and Light show the tags like Java's/Kotlin's doc tags.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes (server tests actually run, not skipped).
- Existing `TealServerTest` cases unchanged.

## Comments
