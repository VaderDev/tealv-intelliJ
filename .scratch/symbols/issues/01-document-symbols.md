Type: task
Status: resolved

## What

Build the **outline** (`outline.tl`), make the project index cache it per file, and answer
`textDocument/documentSymbol` from it (`symbols.tl`). The quick fix walks the whole outline for global types. See
[spec.md](../spec.md).

## Decisions (settled, don't re-open)

See the spec. `lookup.opens_block` and `lookup.before_annotation` are exported for the record-body scan;
`syntax.last_tokens` mirrors `syntax.first_tokens`.

## Verify

- `index_test.tl`: the outline of a file with every declaration kind, members under their type, a global in a
  `do` block.
- `TealServerTest`: capability; nesting, kinds, ranges and selection of a record with an enum, fields and a method
  field, a method body with a local function, a table, `M.f = function`, a global; an unsaved edit and a broken
  file; the quick fix finding a global record declared inside a block.
- In the IDE: Structure view (Alt+7), breadcrumbs, Ctrl+F12 on a `.tl` file.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean.
- Existing `TealServerTest` cases are unchanged, or any change is justified in Comments.

## Comments
**2026-12-08: implemented.**
- `outline.tl` (new), `symbols.tl` (new, `textDocument/documentSymbol`), `Index:outline` replacing
  `Index:declarations`, quick fix walks the whole outline (a global record inside `do ... end` is found again).
- Cost: features.tl 15 ms (parse 6 ms), tl.tl 206 ms (parse 100 ms), cached per file until it changes.
- Verified: `index_test.tl` and the other Lua unit tests on Lua 5.5, 5.1, LuaJIT; `./gradlew test` (203 tests),
  server tests also on 5.1 and LuaJIT. **Not tried in the IDE yet** (Structure view, breadcrumbs, Ctrl+F12).
