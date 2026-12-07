Type: task
Status: resolved
Blocked by: 04

## What

Advertise `renameProvider` with `prepareProvider` and answer `textDocument/prepareRename` and
`textDocument/rename` (Shift+F6): every occurrence Find Usages finds, workspace-wide, as one
`WorkspaceEdit`. See [spec.md](../spec.md).

## Decisions (settled, don't re-open)

- Refused, with a message the IDE shows, when the symbol has no declaration by name in the
  workspace: a stdlib or rock global, an implicit `self`, a field of a table whose record tl
  inferred. Renaming only the uses would leave them dangling. Refusal is an LSP error response
  (`rpc.refuse`, RequestFailed), not a crash.
- The new name must lex as one identifier (keywords, `a b`, `1x` refused).
- Constructor keys (`{ x = 1 }`) are occurrences of the field, through the record tl infers at
  the `{`. Before this they resolved as variables: `{ x = x }` would have renamed the key with the
  local.
- No conflict check: a new name that shadows or is shadowed is the user's call.

## Verify

- `TealServerTest`: prepare on a name and off one; refusals for `print` and an implicit `self`;
  a global type across files (not the build dir); a field from a constructor key; a local next to
  a same-named key; invalid new names.
- In the IDE: Shift+F6 on a local, a field and a global type; on `print` the refusal message shows.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, with the Teal build reporting no errors or warnings.
- Existing `TealServerTest` cases are unchanged, or any change is justified in Comments.

## Comments

**2026-12-06: implemented.**
- `features.prepare_rename` / `features.rename`; `rpc.refuse` for planned error responses;
  `syntax.table_keys` (fresh parse, cached per check as `Check.table_keys`) for constructor keys.
- Declaration sites land on the name for every declaration tl records at its first keyword
  (`on_name`): `global record Shape` was at `global`, so Go to Definition now lands on `Shape`
  and the declaration counts as one for rename.
- Three Find Usages tests now also expect constructor keys of their field (`{ x = 1 }`,
  `{ w = 1 }`, `{ sides = 4 }`): a key sets that field, so it is a usage.
- Verified: server tests on Lua 5.4, 5.1 and LuaJIT. **Not tried in the IDE yet**, including
  whether LSP4IJ 0.21 shows the refusal message.

**2026-12-07: user tried it in the IDE.** Works, but preparing took 1-2 s even on small files.
- Cause: prepareRename built the workspace scan (every `.tl` file type-checked) before the dialog
  opened. Reproduced on this repo: 1.85 s, almost all of it the vendored 15k-line `tl.tl`.
- prepareRename now decides in the main env (`check_renameable`: declaration site on a token
  spelling the name, in a `Workspace:contains` file): 0.0 s. Rename re-checks the same, then scans.
- The scan is narrowed to files mentioning the name as a whole word (`Workspace:scan(word)`), for
  Find Usages and Go to Implementation too. Rename of `to_path` here: 0.9 s (a matching file
  requires `tl`, which loads `tl.tl`); of `path`: 1.8 s (`tl.tl` itself mentions it).
- Found on the way: `function M.f()` couldn't be renamed, and Find Usages from its call missed the
  body once calls landed on the name. Every declaration site now moves to the name in one place
  (`declaration_site` over `recorded_site`); `definition on a required module's function jumps into
  that module` now expects the name (5:11), not `function` (5:0).
- Live (in-place) rename: LSP4IJ 0.21 has only the dialog (`LSPRenameHandler`,
  `LSPRenameRefactoringDialog`). In-place would be plugin code of our own (a `renameHandler`
  running a live template over the documentHighlight ranges). User declined on 2026-12-07: the
  plugin stays a thin LSP4IJ shell (ADR 0001); the dialog it is.
- Locals skip the scan (`file_local_occurrences`, inside `workspace_occurrences`): rename of the
  local `path` in server.tl 1.8 s -> 0.005 s, Find Usages 2.0 s -> 0.003 s. An exported local
  (`return { twice = twice }`) still scans, so `util.twice` callers are renamed with it. The scan
  used to also rename an unrelated field elsewhere holding the local's function
  (`{ twice = util.run }`); the in-file path doesn't.
