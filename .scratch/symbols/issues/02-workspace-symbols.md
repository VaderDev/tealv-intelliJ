Type: task
Status: ready-for-agent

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
