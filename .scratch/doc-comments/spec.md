# Spec: doc comments in hover and completion

Status: stage 1 done (01-04, checked in the IDE by the user); stage 2 (05, 06) needs triage.
Glossary in [CONTEXT.md](../../CONTEXT.md) (**Teal server**); adds **doc comment** (see Decisions).

## Problem

Hovering a function, local, record, field or type in a `.tl` file shows only its type
(`features.hover` -> `hover_text`, a ```` ```teal ```` block). The comment written above the
declaration never shows, in the hover popup, Quick Documentation (both `textDocument/hover` in
LSP4IJ) or the documentation popup beside the completion list. Nothing in the server reads
comments today.

## Findings (2026-12-06)

- tl's lexer keeps comments: `Token.comments: {tl.Comment}` (`x`, `y`, `text` with the `--`
  markers) on the token that **follows** them. The server requires tl >= 0.24.8 (tl_select), so the
  field is always there, for open documents (`doc.check.tokens`) and disk files
  (`Workspace:tokens_of`) alike.
- Probe on a fixture (vendored tl 0.24.8), where the comments land:
  - `local function add` / `local record M` / `function M.go` -> on the statement's first token
    (`local`, `function`), not on the name.
  - a record field `a: integer` -> on `a` itself.
  - **trailing** `a: integer -- note` -> on the next line's first token (`b`), so a naive read
    gives `b` the doc meant for `a`.
  - comments above a blank line are on the same token too (`-- Unrelated header` rides along).
- tl's parser has the attach rule (`get_attached_comments`: only the comments directly above,
  consecutive, no blank line; a long comment only if it ends right above), but it is local to
  tl.lua and its results (`Node.comments`, `field_comments`) never reach the type report.
  Reimplement the rule in the server (small), don't parse twice.
- `definition_at` already finds every hoverable symbol's declaration (locals, fields in a record
  body, `function M.f` on `local M = {}`, types, other files via `tokens_of`). Its last-resort
  branch ("a field with no position of its own: go to the record") is a location but not the
  symbol's declaration; a doc from there would be the record's doc.
- LSP4IJ 0.21.0 renders hover and documentation markdown with flexmark (tables, strikethrough,
  autolink extensions) and supports `completionItem/resolve` (`LSPCompletionFeature
  .isResolveCompletionSupported`). Completion items today carry `label`, `kind`, `detail` only.

## Goal

Hover on any use or declaration of a symbol, and the documentation popup of a completion item,
show the doc comment of its declaration, wherever that declaration lives in the workspace, with
Doxygen-style tags rendered.

## Decisions (settled, don't re-open)

- **doc comment**: the comments directly above a declaration's line plus the trailing comment on
  that line. Above: consecutive comment lines, or one long comment `--[[ ]]` (any `=` level)
  ending on the line above; a blank line cuts. Read off the **first token of the declaration's
  line**. Any comment spelling counts (`--`, `---`, `--!`, long comments). A trailing comment
  belongs to its own line's declaration, never to the next one; shown after the above-comments.
- Text is **markdown** (LSP's and LuaLS's default; LSP4IJ renders it). Comment markers stripped
  (`--`/`---`/`--!` plus one space; long-comment delimiters; common indentation), lines kept
  as written, so plain lines flow into one paragraph as markdown does. Doxygen tags are the
  exception (ticket 04).
- One declaration finder for definition, hover and completion: split `definition_at` into a
  tl-position lookup (`file, y, x` + whether it is the symbol's own declaration) and the
  `workspace:location` wrapping. No doc from the "go to the record" fallback.
- `docs.tl` owns everything about comments: extraction (tokens + declaration position -> doc
  lines), Doxygen parsing, markdown rendering. Pure token/text logic, no LSP or type report,
  unit-tested in `src/test/teal/docs_test.tl`.
- Hover: existing ```` ```teal ```` block(s), then the rendered doc. Empty doc -> hover unchanged.
- Completion: doc via `completionItem/resolve` (`resolveProvider = true`), not on every item up
  front; each item's `data` carries its declaration's `file, y, x`.
- Stdlib / `stdlib.d.tl` symbols: nothing (no file on disk to read).
- Signature help stays as it is (not asked for); `@param` docs per parameter there would be a
  cheap follow-up once 04 lands.

## Issues

1. [01: Doc comment extraction](issues/01-doc-comment-extraction.md)
2. [02: Hover shows the doc comment](issues/02-hover-shows-doc-comment.md) (blocked by 01)
3. [03: Docs in the completion popup](issues/03-docs-in-completion-popup.md) (blocked by 02)
4. [04: Doxygen-style tags](issues/04-doxygen-style-tags.md) (blocked by 01)

Stage 2 (user requests after trying stage 1 in the IDE, 2026-12-06):

5. [05: Doc skeleton on Enter after `---`](issues/05-doc-skeleton-on-enter.md)
6. [06: Highlight doc tags in comments](issues/06-highlight-doc-tags.md)
