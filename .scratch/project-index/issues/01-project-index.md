Type: task
Status: resolved

## What

The project index of the [spec](../spec.md): `index.tl`, owned by `Workspace`, replacing `requires.tl`'s
`tl_files` walk and `find_global_declarations` line scan. The missing-require quick fix asks it for files
mentioning the type name, then their global type declarations; the scan asks it for files mentioning the word.

## Decisions (settled, don't re-open)

See the spec. The quick fix keeps its current reach (`unknown type X`, global record/enum/interface/type);
extending it to global functions and variables is TODO item 6.

## Verify

- `index_test.tl`: walk filtering, whole words, declaration kinds/scope/container/positions, caching until a
  report, created and deleted files, folder created and deleted, paths outside the workspace's folders, open
  document text, an unwatched index re-reading.
- `TealServerTest`: a module created after the first quick fix is offered once watched; a folder moved and
  reported as the folder alone; a global declared in unsaved editor text; the registration's three watchers.

## Acceptance (every issue)

`./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean; existing TealServerTest cases unchanged
unless justified.

## Comments

**2026-12-07: implemented.**
- `index.tl` (new), `paths.key` (was `workspace.tl`'s `file_key`), `Workspace` feeds the index from
  open/change/close and `disk_changed`; `Workspace:files` gone; `requires.tl` lost its walk; the quick fix's
  filter (`global_type_files`) sits in `features.tl`. Server registers `**/*` (kind 5) beside the two globs.
- Changed test, justified: `references follow unsaved edits to the open file and files saved since` made a new
  `third.tl` visible through an unrelated `didSave`; it now reports `third.tl` as a watched create, as LSP4IJ
  does. The registration test lists the third watcher. `requires_test.tl` lost the line-scan checks, now in
  `index_test.tl`.
- Server tests green on Lua 5.5, 5.1 and LuaJIT (none skipped).
- Not verified: the IDE. In particular that LSP4IJ sends a folder move or delete through the `**/*` watcher
  (read from its bytecode: per-event glob match with kinds honored), and Windows (`dir` walk, `paths.key`).
