Type: task
Status: resolved

## What

`textDocument/formatting` and `textDocument/rangeFormatting` in the Teal server, per [spec.md](../spec.md).

## Decisions (settled, don't re-open)

See the spec. Structure comes from tl's parse tree, not text patterns: binary operators from `op` nodes (so
`f<T>`, `<const>` and unary `-` are told apart), statement starts from `statements` nodes, function types
(no body, no `end`) from `function` type nodes, `record`/`enum`/`interface` blocks from their type nodes
(both are also plain names: `{ record = 1 }`).

## Verify

- `format_test.tl`: every rule, plus long strings, CRLF, a last line without newline, macroexp, `.lua` paths,
  UTF-16 edit columns, ranges; each fixture is also checked to be a fixed point.
- `TealServerTest`: capabilities, tabs vs spaces from the request, range formatting, null for a broken text.
- Real code: the server's own sources and tests (`src/main/teal`, `src/test/teal`) format to themselves.
- IDE: Reformat Code on a `.tl` file and on a selection; check which indent size LSP4IJ sends for `.tl`.

## Acceptance (every issue)

`./gradlew test buildPlugin` passes; existing TealServerTest cases unchanged.

## Comments

**2026-12-06: implemented.**
- New `format.tl` (formatter, edits) and `syntax.tl` (tl tree mirror, `children`, `first_token`, token index,
  moved out of `breakpoints.tl`, which now uses it). `server.tl` advertises and answers both requests.
- tl's parser inserts a `;` token of its own before a line opening with `(`; the formatter parses a copy of the
  token list so that token never counts as text. Found by the re-lex check on `third_party/tl/tl.tl`.
- `language-configuration.json`: Enter also indents after `pcall(function()`, `interface` and a trailing `(`
  (row in `CHANGES-vscode-teal.md`). Patterns checked against sample lines, not in the IDE.
- Verified: `./gradlew test buildPlugin` (Linux, Lua 5.5; 76 server tests, none skipped); `format_test` and
  `breakpoints_test` on Lua 5.1, 5.2, 5.3, 5.5 and LuaJIT. The server's sources format to themselves;
  `tl.tl` formats in about 0.5 s (its top-level `do` gets indented; aligned `=` and wrapped lines change).
**2026-12-06: colon rules.** Annotation `:` -> `x: T`, method `:` -> `a:m()` (op nodes, `record_function`
with `is_method`), map `:` found from the map type's `values` node and left as written. Verified: 133 tests on
Linux, Lua 5.5; server sources still format to themselves; on `tl.tl` `t:Type` -> `t: Type`, `):(` -> `): (`.
User reported the formatter's previous state tested fine (2026-12-06); the colon rules aren't tried in the IDE yet.

**2026-12-06: braces, calls, double continuation.** Brace roles from the tree: `array`/`map`/`tupletable` type
nodes and `literal_table` nodes sit on their `{`, a call's `@funcall` op on its `(` or `{`; parameter lists from
`argument_list` nodes and, in function types, the `(` after `function` (and `<...>`). Map `:` now tight.
Wrapped lines +2 levels; 7 such lines in `diagnostics`/`features`/`lookup`/`semantic.tl` reformatted to match.
Verified: 133 tests on Linux (Lua 5.5), `format_test` on 5.1, 5.3, LuaJIT; server sources format to themselves;
`tl.tl` still formats (0.5 s). Not tried in the IDE.

**2026-12-06: committed.** User: count the IDE testing as passed, they report back if anything breaks.

- **Not verified** (first round): anything in the IDE (Reformat Code, the indent size LSP4IJ sends for `.tl`, Enter
  indentation), Windows, Lua 5.4.
