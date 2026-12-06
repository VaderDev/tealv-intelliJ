# Spec: formatting `.tl` files

Status: done (all issues resolved).
Glossary in [CONTEXT.md](../../CONTEXT.md) (**Teal server**, **LSP4IJ**, **TextMate route**). Research in
[map.md](map.md). Fits [ADR 0001](../../docs/adr/0001-lsp-client-architecture-for-teal-plugin.md) as is: one more
LSP answer from the Teal server.

## Problem

Code | Reformat Code does nothing in a `.tl` file: the Teal server offers no formatting, and the plugin has no
formatter of its own (no PSI, by design).

## Goal

Reformat Code (whole file or selection) fixes indentation and a few spacing rules, without reflowing code.

## Decisions (settled, don't re-open)

- **Own formatter in the Teal server** (`format.tl`), not Cerulean (user, 2026-12-06). `textDocument/formatting`
  and `textDocument/rangeFormatting`; LSP4IJ maps both onto Reformat Code.
- **Rules** (user, 2026-12-06):
  - Indentation from the block and bracket structure; a wrapped expression line gets two extra levels (user,
    2026-12-06; was one).
  - One space around binary operators (`+ - * / // % ^ .. == ~= < > <= >= and or` and the bitwise ones) and `=`.
  - One space after a comma, none before.
  - No space after `(` or before `)`.
  - A type annotation's `:` gets none before, one after (`x: T`, `): T`, `...: T`); a method's and a map type's
    `:` none on either side (`a:m()`, `function R:m()`, `{K:V}`) (user, 2026-12-06).
  - Braces (user, 2026-12-06): a table gets one space inside (`{ name = "bar", age = 21 }`), a table type none
    (`{number}`, `{K:V}`, `{A, B}`), a call's table argument none (`foo{0, 1}`: its braces stand in for
    parentheses, keyed or not), an empty table none (`{}`). Only between tokens on one line: a `{` ending its
    line stays as is.
  - No space before a call's `(` or `{` (`f (x)` -> `f(x)`, `foo {1}` -> `foo{1}`) or a parameter list's `(`
    (`function (x)`, `function f (x)`, `function (integer)` in a type) (user, 2026-12-06). Not before a string
    argument (`require "x"`), nor a `(` that's no call (`if (a)`).
  - "One space" is exact: wherever a rule asks for one, excess spaces collapse (user, 2026-12-06).
- **Never moves code between lines**: no joining, no wrapping, line count unchanged.
- **Left as written** (decided while implementing): the gap next to a comment (trailing-comment alignment), long
  strings and block comments, unary operators, `f<T>` and `<const>`, spacing inside `[ ]`. Column-aligned `=`
  collapses (`NIL       = 1` -> `NIL = 1`).
- **Wrapped lines**: a line continues an expression when, directly in a block, it doesn't start a statement;
  inside brackets, when the token before it isn't the bracket or a `,`/`;`. Type bodies never continue. A
  `then`/`do` on a wrapped line opens its body one level below the statement (`if a\n      and b then` ->
  body at +1 from `if`, the wrapped line at +2). Alignment to a column (`and` under `lex_decimals`) becomes two
  levels.
- **Indent unit from the editor**: LSP `FormattingOptions` (`tabSize`, `insertSpaces`), i.e. the IDE's indent
  settings for the file (Other File Types, or `.editorconfig`). No setting of ours.
- **Safety**: no edits when the text doesn't lex or parse, when blocks don't balance, or when the result
  doesn't re-lex to the same tokens and comments.
- **Edits**: one per changed line, spanning only the changed part, columns in UTF-16 units.
- **Enter indentation** stays with the TextMate route (`indentationRules` in `language-configuration.json`);
  no `textDocument/onTypeFormatting` yet.

## Issues

1. [01: Reformat Code for `.tl`](issues/01-reformat-code.md)
