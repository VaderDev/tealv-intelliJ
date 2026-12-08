# Spec: navigation across fields and files

Status: done (all issues resolved). Glossary in [CONTEXT.md](../../CONTEXT.md) (**field declaration**, **method body**, **workspace**).

## Problem

Two reports from real projects:

- `journal-rpg/src/journal/session.tl`: Cmd+click on `replyStrokes` in `function Session:replyStrokes` (line 159) goes to the record field on line 91, but lands on col 17 (the `function` type) instead of the name. From the field declaration on line 91, Cmd+click, Find Usages and definition all return nothing, so there is no way to get from a field declaration to its method body or its calls. (`Session` on line 27 works: definition resolves to itself, and LSP4IJ falls back to usages.)
- `picolo-rpg/src/engine/levitation.tl`: Find Usages on `global record LevPose` (line 20) lists only hits in `levitation.tl`, missing e.g. `cards.tl:572`. `features.references` only scans the current document.

## Goal

From a field declaration, a call or a method body, you can reach every usage and every method body of that field, in any file of the workspace.

## Decisions (settled, don't re-open)

- **Go to Definition on a field use lands on the field declaration's name** (`replyStrokes` at 91:3), for every field, function-typed or not. Calls (`self:replyStrokes(...)`) go to the field declaration, not the method body. A method body with no field declaration (`function M.f()` on `local M = {}`) stays its own definition, as today.
- **Find Usages lists method bodies alongside calls.** From the field declaration, a call or a method body, the list is the same.
- **Go to Implementation (`implementationProvider`) leads to the method bodies** of a function-typed field, from the field declaration, a call or a method body. It lists all of them when there are several (IntelliJ shows a chooser). On anything else (a record name, a local, a non-function field) it returns nothing.
- **Method body spellings:** `function R:f(...)`, `function R.f(...)`, and an assignment `R.f = function(...) end` (`love.mousepressed = function` in `journal-rpg/src/main.tl`).
- **Search reach: the whole workspace**, for both Find Usages and Go to Implementation: every `.tl` file under the root, `.d.tl` included, skipping `tlconfig.lua`'s `build_dir` and hidden folders (`.git`, `.scratch`, …). Open documents count with their editor text, other files as on disk.
- **Workspace check timing:** the workspace is type-checked lazily, on the first workspace-wide request, into an env of its own (so other files' globals never reach the open documents' diagnostics), and reused until any text it saw may have changed: an env rebuild, or an open, edit or close (amended by ticket 02). Measured cost: `picolo-rpg`, 60 files / ~10k lines, 0.12s and ~19 MB without the LÖVE definitions loaded; expect somewhat more with them. Amended by ticket 05: the scan holds only the files that mention the name as a whole word (what they require still loads), so code leaning on globals of files it never requires may resolve differently.
- **Highlight usages** (ticket 04): Find Usages' matching in the current file only, against the
  main env, with writes (declaration, method body, assignment target, constructor key) told apart.
- **Rename** (ticket 05): Find Usages' occurrences, workspace-wide, as one edit. Refused with a
  message when the symbol has no declaration by name in the workspace (stdlib or rock global,
  implicit `self`, field of an inferred table). prepareRename decides in the main env, without
  the scan, so the dialog opens at once; the scan runs on confirm. Amended by ticket 07: also
  refused when the new name would change what a name means (shadowed, capturing, redeclared).
- **Locals stay in their file** (ticket 05): Find Usages, rename and Go to Implementation skip the
  scan for a local whose every occurrence in its file is a plain use. Lua scoping keeps other files
  from naming it; a table key or `.name` resolving to it (`return { f = f }`) sends it to the scan.
  A field elsewhere that merely holds the local's function (`{ g = util.run }`) is not one of its
  occurrences.
- **Declarations land on their name** wherever their line spells it (`local function f`,
  `global record R`, `function M.f()`), for every way of reaching them (ticket 05).
- **Constructor keys** (`{ x = 1 }`) are usages of the field of the record tl infers for the
  constructor, never variables.
- **Out of scope:** Go to Implementation from an interface to the records that implement it (`record X is I`). Possible later.

## Issues

1. [01: A field declaration resolves to itself](issues/01-field-declaration-resolution.md)
2. [02: Workspace-wide Find Usages](issues/02-workspace-wide-find-usages.md)
3. [03: Go to Implementation](issues/03-go-to-implementation.md) (blocked by 02)
4. [04: Highlight usages](issues/04-highlight-usages.md) (blocked by 02)
5. [05: Rename](issues/05-rename.md) (blocked by 04)
6. [06: Rename leaves callers checked against the old module](issues/06-rename-leaves-callers-stale.md) (bug, resolved)
7. [07: Rename conflict check](issues/07-rename-conflict-check.md)
