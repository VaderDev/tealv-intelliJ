Type: task
Status: resolved

## What

Advertise `documentHighlightProvider` and answer `textDocument/documentHighlight`: the occurrences of
the symbol under the caret in the current file, reads and writes told apart. See [spec.md](../spec.md).

## Decisions (settled, don't re-open)

- Same matching as Find Usages (same name, same definition), limited to the current file and run
  against the main env: a caret move never waits for a workspace scan.
- Write: the declaration, a method body (`function R:f`, `R.f = function`), an assignment target
  (`x = 1`, `p.x = 1`), a constructor key (`{ x = 1 }`). Everything else is a read. The first name
  of `a, b = 1, 2` reads as a read; telling it from `{ a, b = 1 }` takes more than the next token.

## Verify

- `TealServerTest`: a local with a same-named local in another function; a field from its
  declaration, method body and call; null on a keyword.
- In the IDE: caret on a name highlights its uses, writes in the write-access color.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, with the Teal build reporting no errors or warnings.
- Existing `TealServerTest` cases are unchanged, or any change is justified in Comments.

## Comments

**2026-12-06: implemented.**
- `features.highlights`, on `occurrences_in` (Find Usages' matching, now over any documents and
  type report).
- Verified: server tests on Lua 5.4, 5.1 and LuaJIT. **Not tried in the IDE yet.**
- `an unknown request gets a method-not-found error` used `textDocument/documentHighlight` as its
  unknown method; it now sends `teal/noSuchRequest`.
