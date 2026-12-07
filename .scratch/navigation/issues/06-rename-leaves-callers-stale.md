Type: task
Status: resolved

## What

Bug, reported by the user on 2026-12-07 in the `teal` project (`../teal`, `tlconfig.lua` has
`include_dir = { "scripts" }`). After a rename, the open file is checked against the renamed
module's old text until an open file is saved. The rename's edits themselves are correct.

Repro in the IDE:

1. Open `scripts/hello-shop.tl`; `scripts/shop/cart.tl` stays closed.
2. Shift+F6 on `add` in `cart:add("apple", 45, 12)` (line 6), rename to `asd`.
3. Every `cart:asd(...)` in `hello-shop.tl` now has the error `invalid key 'asd' in record 'cart'
   of type Cart` and the plain member color, not member function. `cart.tl` on disk already has
   `function Cart:asd(`. `hello-shop.tl` on disk still has `cart:add`, so its editor holds the
   edit unsaved. The error doesn't go away on its own.

Reproduced against the server (2026-12-07, after commit 894875b) on a copy of the project, by
replaying what the IDE sends:

| Step | Server sees | hello-shop.tl diagnostics |
|---|---|---|
| rename answered | 4 edits in hello-shop.tl, 1 in cart.tl | none |
| IDE applies the edit | `didChange` for hello-shop.tl only | 4 x `invalid key 'asd'` |
| cart.tl written to disk | nothing (closed file) | |
| next edit of hello-shop.tl | `didChange` | still 4 x `invalid key 'asd'` |
| hello-shop.tl saved | `didSave` | none (fixed) |

Why:

- The env loads `shop.cart` from disk, once, and keeps it (`workspace.tl` env policy, ADR 0001
  third and sixth amendments). A `didChange` re-checks the open file against that cached module.
- Only `didSave` makes the server compare the modules it loaded with their files (commit 894875b,
  `Workspace:save`). LSP4IJ sends `didSave` only for files open in an editor, so writing the
  closed `cart.tl` reaches the server as nothing.
- LSP4IJ seems to save a closed file it edits right away: `LSPIJUtils.doApplyEdits` ends in
  `FileDocumentManager.saveDocument` when its boolean flag is set. That matches the user's disk
  state, cart.tl written and hello-shop.tl not, but the call site and the flag's value weren't
  traced. Confirm before relying on it.
- The member color follows from the same stale type: tl doesn't know `asd`, so semantic tokens have
  no function type for it.

The same goes for any change to a closed module the open files require: a `git checkout`, another
tool's edit, a rename of a global or record field declared in a closed file.

## Options (decided: 1, see Comments)

1. **Watch the files** (`workspace/didChangeWatchedFiles`, TODO "Files changed on disk"). Register
   `**/*.tl` (and `tlconfig.lua`) through `client/registerCapability`; LSP4IJ has a
   `FileSystemWatcherManager`. A change to a loaded module, or a created file, runs what
   `Workspace:save` does now. If LSP4IJ does save closed files on applying the edit, this covers
   the rename within a moment, and covers checkout and other tools too. Leaning this way: it is
   the general mechanism the save handling only approximates.
2. **Overlay the rename's own edits.** The server knows the new text of every closed file it
   edits. It could keep that text and serve it in place of the disk text when tl loads the module:
   wrap `tl.search_module` to hand `tl.check_file` an object with `read`/`close`. That works even
   before the disk write, but it guesses: the user may cancel the preview or undo, and the overlay
   must be dropped once the disk matches. More moving parts.
3. **Rebuild after answering a rename.** No use on its own: the disk may not have the new text yet
   when the next check runs.

## Verify

- New TealServerTest: open a file that requires a closed module, rename a member of that module
  from the open file, write the module's new text to disk, then send what the chosen fix needs
  (a `workspace/didChangeWatchedFiles` notification for option 1). The open file's diagnostics
  must clear with no `didSave`. The closest existing test is `saving any file picks up a closed
  module changed on disk`.
- In the IDE, the repro above: no error and the member function color on `cart:asd` once the
  rename completes, with hello-shop.tl still unsaved.
- Leave the user's `../teal` checkout alone (it has their uncommitted `cart.tl`/`tlconfig.lua`);
  probe on a copy.

## Acceptance (every issue)

`./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean; existing TealServerTest
cases unchanged unless justified.

## Comments

**2026-12-07: fixed with option 1, file watching** (ADR 0001 seventh amendment).
- LSP4IJ 0.21.0, checked in its bytecode: advertises `didChangeWatchedFiles.dynamicRegistration`, and its
  VFS listener forwards every content change matching a registered glob, open file or not (an open
  file's save goes out as `didSave` and as a watched change). `LSPIJUtils.applyWorkspaceEdit` passes
  save=false, so the save of the closed `cart.tl` comes from the IDE's refactoring, not LSP4IJ; either
  way the write reaches the server now.
- Server: registers `**/*.tl` and `**/tlconfig.lua` on `initialized`. Saves and watched changes share
  `Workspace:disk_changed`: `tlconfig.lua` re-reads the config and rebuilds; otherwise every module
  name the env's requires looked up is looked up again, and a different file or text (a module once
  missing included) rebuilds. Nothing else re-checks, so the double report of a save costs nothing.
- Module text is captured as tl reads it (`tl.search_module` answered from text the server read),
  which closes the old gap where a write landing mid-check went unnoticed: exactly the rename case.
  Fallback for a tl that bypasses it: the old after-check read.
- The member color: the server now sends `workspace/semanticTokens/refresh` after every re-check it
  starts itself (LSP4IJ advertises `refreshSupport`); without it colors stayed stale until the next edit.
- Tests: `a closed module written by a rename re-checks its callers without a save` (also checks the
  refresh and that `cart:put` is a method token), `the server asks to watch tl files and tlconfig lua`,
  `a watched module created on disk re-checks the files that could not find it`, `a changed tlconfig
  lua moves the module folders`; all four fail on the old server. Replayed the repro on a copy of
  `../teal`: 4 x `invalid key 'asd'` after the edit, none after the watched change (also with the
  capture hook disabled). `references follow unsaved edits...` lost a wait on the publish after saving
  a file no require looked up; that save re-checks nothing now.
- Not checked: the IDE itself (the repro above in CLion/IntelliJ, colors included) and Windows.

**2026-12-07: second round, after the user's IDE check** (ADR 0001 eighth amendment). Still slow to recover,
colors never recovering, with `cart.tl` open too. The server needed 9 ms once told; the delay was the telling:
LSP4IJ's rename goes through `LSPIJUtils.applyWorkspaceEdit` with save=false, so a closed `cart.tl` reached
disk at the IDE's autosave, and an open one reached the env only at its own save (modules came from disk).
LSP4IJ's handling of `workspace/semanticTokens/refresh` looks right in its bytecode (clears its token cache,
restarts the daemon), so colors were waiting on the same thing.
- Server: an open document is the source of its module (`lookup` asks `document_at`); `Workspace:settle`
  compares every require's current source with what the env loaded and rebuilds on a difference. Saves and
  watched changes settle too; the new `teal/settle` notification settles on its own.
- Plugin: `TealSettleNotifier` sends `teal/settle` 500 ms after `.tl` edits pause, at most every 5 s while they
  don't (`Debouncer`, timings the user's); `TealClosedFileSaver` saves an edited closed `.tl` file at once.
- Tests: `edits to an open module reach the files requiring it on teal settle` (also: its later save rebuilds
  nothing), `teal settle with nothing changed re-checks nothing`, `DebouncerTest` (fake clock). Green on Lua
  5.5, 5.1 and LuaJIT.
- Not checked: the IDE (rename with `cart.tl` open and closed, callers and colors within ~0.5 s), Windows.
- Then (user): a tab closed with unsaved edits left them in the IDE only. `TealClosedFileSaver` also saves on
  `fileClosed` once no editor shows the file, so every `.tl` file the server reads from disk matches the IDE.
- Regression of the second round (user: "now it only renames one"): with both files open, a rename after
  an unsaved one edited only the call at the caret. The env loaded open modules' editor text, the Find
  Usages/rename scan still the disk, so the scan's calls no longer linked to the declaration. Both envs now
  load modules through one `serve`; test `rename across an unsaved rename of an open module reaches every
  file` (fails without the fix with the reported single edit).
