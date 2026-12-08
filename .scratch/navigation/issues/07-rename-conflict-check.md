Type: task
Status: resolved
Blocked by: 05

## What

Rename (ticket 05) took any valid new name. Refuse one that changes what a name means, with a
message naming the conflict and where (`rpc.refuse`, as the other refusals). See [spec.md](../spec.md).

- The renamed symbol gets shadowed: one of its uses would reach another, existing `new_name`
  declared in an inner scope.
- The renamed symbol captures: an existing use of `new_name` would reach it instead of what it meant.
- `new_name` is already declared in the same scope: a local, a global another file declares, a
  record field, a method.

A new name that only shares its spelling with something unrelated (another function's local,
another record's field) still goes through.

## Decisions (settled, don't re-open)

- **Re-resolve, don't model Lua's scoping.** The rename's edits are applied to the texts holding
  occurrences and checked; then every renamed identifier must still reach the renamed declaration,
  every other identifier spelled like either name (in the re-checked files) the place it reached
  before (columns moved by the edits), and the edited files must report no new parse or type
  error and no new `redeclaration` warning.
- **New shadowing counts**, even with no use captured: tl reports it as `redeclaration` (an error
  under this repo's `warning_error`), and it is also how a same-scope duplicate (`local b` twice,
  a duplicate method) shows when nothing uses it. So renaming a top-level local to a name some
  function declares locally is refused.
- **Where the check runs:** a local's in its own file, checked in a fork of the main env (its
  requires stay loaded, nothing else is checked). Anything else in a fork of the rename's scan,
  which now holds the files mentioning the new name too (`Workspace:scan(old, new)`). A fork
  (`Workspace:recheck`) drops the modules, results and globals of the edited files and of every
  file requiring one (tl's `Result.dependencies`), shares the rest, and checks again only the
  scan's documents among those. Files mentioning `new_name` that reach no edited file aren't
  re-checked: only globals could change their meaning, and a clashing global shows in the edited
  file (redeclaration error, or its uses resolving to the other declaration).
- **Messages, by how much they explain:** a new parse error first (resolution in a file that
  doesn't parse is guesswork: a record field declared twice), then a name that would mean
  another declaration, then tl's other new reports, then a name that would resolve to nothing.
  - `Can't rename `x` to `y`: the `x` at rn.tl:4 would then mean the `y` declared at rn.tl:3`
  - `Can't rename `y` to `x`: `x` at rn.tl:4 would then mean the renamed `y``
  - `Can't rename `a` to `b`: tl would then report at rn.tl:2: variable shadows previous declaration of 'b' ...`
  - `Can't rename `n` to `m`: tl would then report at rn.tl:3: attempt to redeclare field 'm' ...`
  - `Can't rename `x` to `y`: `y` at main.tl:12 would no longer resolve`
  Paths are relative to the root.

## Verify

- `TealServerTest`, "rename conflict check": shadowed, capturing, same-scope local, record field
  and method, a global another file declares (and a free name for it goes through), coincidences
  with another function's local and another record's field.
- Cost on this repo (`renameEdits` timing via a scratch LSP driver, Lua 5.5, container).
- In the IDE: Shift+F6 to a conflicting name shows the message; a free one renames as before.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean.
- Existing `TealServerTest` cases unchanged.

## Comments

**2026-12-08: implemented.**
- `workspace.tl`: `Workspace:scan(...)` takes several names; `Workspace:recheck(base, documents,
  changed)` checks what-if texts in a fork of `base` (`fork`, `spread_stale`); `Scan.view`, the
  workspace as a scan's documents read (tokens, locations and module loads see their texts), so
  `declaration_site` resolves in the edited texts unchanged.
- `features.tl`: `refuse_conflicts` (renamed texts, recheck, the three checks);
  `workspace_occurrences` also returns the documents it searched.
- Measured on this repo (server.tl open, Lua 5.5, two runs), before -> after: rename of the
  module function `uri.to_path` 1.10 -> 1.10-1.29 s (with its scan cached: 0.03 -> 0.14-0.17 s);
  of the field `Document.path` 2.74 -> 2.40-2.83 s (noise); of a local 0.012 -> 0.02-0.07 s. The recheck reloads
  the server modules the edits reach, never `tl.tl` unless it mentions the new name. Well under
  double, so no narrowing beyond the dependency closure.
- Tests: six new `TealServerTest` cases; existing ones unchanged. Green on Lua 5.5, 5.1 and LuaJIT.
- Not verified: the IDE (how LSP4IJ 0.21 shows a long refusal message in the rename dialog),
  Windows. Unhandled by design: code leaning on globals of a file it never requires, as for the scan.
