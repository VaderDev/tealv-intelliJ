Type: task
Status: resolved

## What

Advertise `workspaceSymbolProvider` and answer `workspace/symbol` (Go to Symbol, Search Everywhere) from the
project index's outlines of every workspace file. See [spec.md](../spec.md).

## Decisions (settled, don't re-open)

- Same SymbolKind mapping as document symbols (one table in `symbols.tl`).
- `name` is the declaration's own name (`update`), `containerName` what holds it: the enclosing outline symbols
  joined with `.` (`Player.Stats` for `hp`), or the table a function is declared on (`Player` for
  `function Player:update()`). Location: the name's range.
- Enum values are left out: string literals, noise in Go to Symbol.

## Verify

- `TealServerTest`: capability; symbols across files, open (editor text) and closed (disk); nested type and
  field with their container; a method body; query filtering.
- In the IDE: Ctrl+Alt+Shift+N (Go to Symbol) finds a record field, a method, a nested type in a closed file.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean.
- Existing `TealServerTest` cases are unchanged, or any change is justified in Comments.

## Comments
**2026-12-08: implemented.**
- `symbols.workspace` (`symbols.tl`), `workspace/symbol` and `workspaceSymbolProvider` in `server.tl`,
  `WorkspaceSymbolParams` / `SymbolInformation` in `lsp.tl`. Walks `Index:files()` and each cached
  `Index:outline`; an open file answers with the client's own uri.
- What LSP4IJ 0.21 does (`AbstractLSPWorkspaceSymbolContributor`, IntelliJ 2024.2's
  `DefaultChooseByNameItemProvider`): `processNames` sends the pattern as typed (`*upd`); the IDE
  matches the names that come back with its MinusculeMatcher (camel humps, case-insensitive), then
  sends one more `workspace/symbol` per matching name, with that exact name, and matches each item's
  name against the whole pattern again. So surplus results get dropped by the IDE; missing ones are
  just lost.
- Matching, decided: case-insensitive subsequence of the query's letters and digits (`*`, spaces,
  `_`, `.` dropped): `pup` finds `playerUpdate`. A superset of what the matcher accepts. Not
  covered: the IDE's keyboard-layout fallback (a pattern typed on a non-Latin layout).
- Empty query: every symbol, as LSP says; the IDE never sends one (Go to Symbol lists nothing
  for an empty pattern).
- No cap: results come in text order, so a cut could drop the IDE's best match. The whole of this
  repo for `""` is 1794 symbols, 456 KB of JSON, 12 to 20 ms to encode.
- `containerName` is sent but LSP4IJ 0.21 ignores it (`WorkspaceSymbolData` keeps name, kind,
  location; the popup shows the file instead). A qualified pattern (`Player.update`) finds nothing
  in the IDE either way: the full name it matches for an LSP item is the bare name.
- Cost on this repo (30 files, 1794 symbols, 1104 of them tl.tl's): the first query 320 ms on
  Lua 5.5, 375 ms on 5.1, 250 ms on LuaJIT (walk plus an outline per file, tl.tl most of it);
  warm 1 to 2 ms, plus the JSON.
- Verified: `./gradlew test buildPlugin` (206 tests, 122 of them `TealServerTest`, on Lua 5.5),
  server tests also on 5.1 and LuaJIT (a wrapper on PATH logged each start). **Not tried in the
  IDE yet** (Ctrl+Alt+Shift+N on a field, a method, a nested type of a closed file).
