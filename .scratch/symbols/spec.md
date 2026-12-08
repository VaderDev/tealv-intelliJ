# Spec: document and workspace symbols

Status: done (all issues resolved).
Glossary in [CONTEXT.md](../../CONTEXT.md) (**outline**, **project index**, **workspace**).

## Problem

Structure view, breadcrumbs and the File Structure popup (Ctrl+F12) are empty for `.tl` files, and Go to Symbol /
Search Everywhere finds nothing in them. The project index knew top-level declarations only, so a global declared
inside a block (`do global record X end`) was lost to the missing-require quick fix too.

## Goal

`textDocument/documentSymbol` and `workspace/symbol`, both answered from one declaration tree per file (the
**outline**), which the project index caches and the quick fix searches whole.

## Decisions (settled, don't re-open)

- **One outline** (`outline.tl`): from tl's parse tree plus the tokens, no type check. Replaces the index's flat
  top-level declaration list (`Index:declarations` -> `Index:outline`).
- **What it holds:** types (record, interface, enum, alias; `local type T = record` is a record) with their
  members: fields, nested types, metamethods, enum values (named as written, quotes kept). Functions (local,
  global, `function a.b:c()`, `local f = function`, file-level `M.f = function`) with the functions and types
  their bodies declare. Variables: the file's top-level locals, and globals wherever declared. Declarations inside
  `do`/`if`/loops count as the enclosing one's; an anonymous function's (a callback's) are left out.
- **Method bodies stay beside their record**, named `Player:update` / `M.helper`, not merged into the record's
  field: children always lie inside their parent's range, which breadcrumbs rely on.
- **Ranges:** first token to last token of the declaration (a type annotation without a value isn't in tl's code
  nodes: `local x: T` ends at `x`). A record member spans to the next member's start, the last to the body's `end`.
  The selection range is the name.
- **SymbolKind:** record Class, interface Interface, enum Enum, alias TypeParameter, function Function, method
  (takes `self`) Method, field Field, variable Variable, enum value EnumMember.
- **Document symbols** use the index's cached outline for a workspace file (editor text while open), a fresh one
  for a file outside the workspace.

## Issues

1. [01: Document symbols](issues/01-document-symbols.md)
2. [02: Workspace symbols](issues/02-workspace-symbols.md)
