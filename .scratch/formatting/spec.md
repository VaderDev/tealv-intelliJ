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
    argument: that one gets one space (`f"x"`, `f  "x"` -> `f "x"`, user, 2026-12-07), nor a `(` that's no call
    (`if (a)`).
  - Rules added 2026-12-07 (user): none around `.` (`a . b` -> `a.b`); one between two words (identifiers,
    keywords, literals, `...`: `function   f` -> `function f`) and between statements sharing a line
    (`f()   return x`); unary `-`, `#` and `~` hug their operand (`- a` -> `-a`; `- -a` keeps its space, `--`
    opens a comment); `;` spaced like `,`; `|` of a union type one space each side (`string | integer`, like
    binary operators); none before `?` (`b?: T`).
  - `not` takes one space after, like `return` (`not(x)` -> `not (x)`): `not(x)` reads as a call (user,
    2026-12-07).
  - Indexing: none before `[` or inside `[ ]` (`foo [ 2 ]` -> `foo[2]`); a table key loses the inner ones only
    (`{ [ "a" ] = 1 }` -> `{ ["a"] = 1 }`) (user, 2026-12-07). `[ [[s]]` keeps its space: `[[[` opens a long string.
  - One space on both sides of a control structure's keywords: `if then elseif else while for in do repeat until`
    (`for k in(t)do` -> `for k in (t) do`, `if(a)` -> `if (a)`); one after `local` and `return`
    (`return(x)` -> `return (x)`) (user, 2026-12-06). `as` and `is` are binary operators already. Not `end` or
    `function`: `end)`, `function(x)`.
  - "One space" is exact: wherever a rule asks for one, excess spaces collapse (user, 2026-12-06).
- **Never moves code between lines**: no joining, no wrapping, line count unchanged.
- **Left as written** (decided while implementing): the gap next to a comment (trailing-comment alignment), long
  strings and block comments, `f<T>` and `<const>`. Column-aligned `=`
  collapses (`NIL       = 1` -> `NIL = 1`).
- **Wrapped lines**: a line continues an expression when, directly in a block, it doesn't start a statement and
  the tokens agree (the line above ends in an operator, `.`, `:` or `,`, or the line can't start one: `..`, `:m()`,
  a string; so `add[` that tl's recovery drops while typing still starts its statement, 2026-12-07);
  inside brackets, when the token before it isn't the bracket or a `,`/`;`. Type bodies never continue. A
  `then`/`do` on a wrapped line opens its body one level below the statement (`if a\n      and b then` ->
  body at +1 from `if`, the wrapped line at +2). Alignment to a column (`and` under `lex_decimals`) becomes two
  levels.
- **Bracket levels**: a bracket with code after it on its line puts the lines inside at +2, all alike
  (`cart:add("cheese",\n      399, 5)`, a parameter list too) (user, 2026-12-06). `(` and `[` do so wherever they
  open (`g(\n      a,\n      b)`): arguments and indices continue an expression (user, 2026-12-07; was +1 at the
  line end). A `{` ending its line keeps +1 for its fields, like a block's statements.
- **Indent unit from the editor**: LSP `FormattingOptions` (`tabSize`, `insertSpaces`), i.e. the IDE's indent
  settings for the file (Other File Types, or `.editorconfig`). No setting of ours.
- **Safety**: a text formats only when it lexes, parses and balances, and the result re-lexes to the same tokens
  and comments.
- **Syntax errors** (user, 2026-12-06): a text that doesn't parse formats per top-level statement. Each line starting
  in column 1 with a statement word or a name starts one (formatted code puts only top-level statements there);
  a statement ends at the next such line where tl's recovered tree is back at its depth, so a missing `end` or
  bracket costs its own statement only. A statement that parses on its own is formatted under the rules above,
  the others stay as written. Weak spot: in code whose inner lines also start in column 1, a statement inside a
  broken one formats from its own first line (which never moves). Type errors never mattered.
- **Edits**: one per changed line, spanning only the changed part, columns in UTF-16 units.
- **Indentation while typing** (2026-12-07, ADR 0001 ninth amendment): `textDocument/onTypeFormatting` on Enter and
  on `d`, `e`, `l`, `)`, `}`, `]`. Each line gets the level Reformat Code gives it, taken from the code above it alone
  (the last top-level statement, blocks still open, tl's recovered tree). Enter indents the new line, and re-indents
  the line it leaves when that starts like a closer (`end` dedented as typed, then grown into `ending`); a closer
  typed first on its line (`end`, `else`, `until`, a bracket) re-indents it. A new line with no token yet continues
  (+2) after an operator, `.`, `:`, `,`, `and`/`or`/`not` in a block; inside brackets by the bracket rule. A bracket
  closer Enter carried along stays after the caret, the line indented for what is typed before it
  (`cart:add("cheese",\n      |)`, `f(\n      |)`, `t[\n      |]`) (user, 2026-12-07); a carried `end` still dedents.
  Enter between braces (`{|}`, outside comments and strings) first moves the closer to a line of its own
  (`TealEnterHandler`, plugin side: an edit starting at the caret makes LSP4IJ move the caret past it),
  then indents both lines; the server re-indents a line starting like a closer below a blank new line. Below a
  `---` line (not `----`, not inside a long string), Enter continues the doc comment: `--- ` at that line's indent
  (user, 2026-12-07). Enter on a blank new line below a block's header (`function f()`, `if a then`, `else`, `do`,
  `repeat`, `record R`...) adds the block's closer (`end`, `until`) on a line below it, at the header's statement indent,
  unless one is there (user, 2026-12-07). Indentation decides: the first code line below at that indent or less
  closes the block only as its closer (`else`/`elseif` too after `then`) at exactly that indent, so a new `if` above
  its function's `end` gets one of its own. Not after an unfinished header (`f(a,`, `if a and`). The edit lands on
  the line below the caret; at the end of the text `TealEnterHandler` adds that line before the Enter. Nothing
  inside a long string or comment, nothing past a lex error. The TextMate `indentationRules` stay as the editor's
  first guess, kept when the server doesn't answer in time.

## Issues

1. [01: Reformat Code for `.tl`](issues/01-reformat-code.md)
2. [02: Syntax errors, hanging brackets, keyword spacing](issues/02-errors-hanging-keywords.md)
