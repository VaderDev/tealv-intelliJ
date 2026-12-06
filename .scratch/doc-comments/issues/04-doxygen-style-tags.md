Type: task
Status: resolved
Blocked by: 01

## What

`docs.tl` renders Doxygen-style commands in a doc comment as structured markdown instead of
raw lines (which markdown would otherwise run into one paragraph). Applies everywhere a doc
shows (hover, completion). See [spec.md](../spec.md).

The set (confirmed by the user, 2026-12-06; anything not listed stays as written):

- Both spellings: `@cmd` and `\cmd`.
- Block commands, only at the start of a comment line; text runs on over the following lines
  until the next command or a blank line:
  - `@brief` / `@short`: marker dropped, text is the summary paragraph.
  - `@param name text`, `@param[in]` / `[out]` / `[in,out]` -> **Params:** list, `` `name` - text ``.
  - `@tparam T text` -> **Type parameters:** (Teal generics).
  - `@return` / `@returns text`, `@retval value text` -> **Returns:**.
  - `@throws` / `@exception text` -> **Throws:** (for `error()` callers).
  - `@deprecated text` -> **Deprecated.** first, above the description.
  - `@note`, `@warning`, `@attention`, `@todo` -> own paragraph, bold label.
  - `@see` / `@sa`, `@since`, `@author`, `@version` -> **See also:**, **Since:**, ... lines.
  - `@code` / `@code{.lua}` ... `@endcode` -> fenced block (`teal` unless a language is given);
    `@verbatim` ... `@endverbatim` -> plain fenced block.
- Inline commands, preceded by whitespace or line start: `\c` / `\p` word -> `` `word` ``,
  `\b` word -> **word**, `\e` / `\em` / `\a` word -> *word*. (`user@example.com` stays: no
  whitespace before `@`.)
- Doxygen's member-after markers: `---<` and `--!<` count as plain comment markers (`<` dropped).
- Layout: deprecated, description, then Params, Type parameters, Returns, Throws, the labelled
  paragraphs, See also/Since/...; sections as a bold label plus a bullet list.

## Findings (2026-12-06): nothing to reuse

- IntelliJ IC 2024.2 (every jar, bundled plugins included) has no Doxygen class. CLion's
  Doxygen rendering belongs to its closed C/C++ language plugin and works on C++ PSI. It isn't
  in IDEA and can't be pointed at a `.tl` comment.
- LSP4IJ 0.21 only converts markdown to HTML (`MarkdownConverter`, flexmark). Its hook
  `LSPHoverFeature.getContent(MarkupContent, PsiFile)` could post-process on the Kotlin side (e.g.
  with the platform's `DocumentationMarkup` section layout), but completion docs take another
  path, and it would move language logic out of the server (ADR 0001: thin Kotlin shell).
- Lua side: LDoc is a whole tool (Penlight dependency, no API to call). LuaLS and EmmyLua render
  their own `---@` annotations internally, and neither exposes that code as a library.

## Decisions (settled, don't re-open)

- Pure text transform inside `docs.tl` (lines in, markdown out); extraction (01) unchanged.
- LuaLS's `---@param name type text` gets no special case: in Teal the type is in the signature,
  so it renders as `` `name` - type text ``.
- Without any command, output is identical to 01's plain markdown.

## Verify

`docs_test.tl` cases: each command above; `@param` continuation over two lines; `@code` block
with blank lines inside; `\c` inline; an email address untouched; a doc with no commands
unchanged. One `TealServerTest` hover case with `@param`/`@return` checking the sections.
IDE (user): how LSP4IJ renders the sections in hover and the completion popup.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes (server tests actually run, not skipped).
- Existing `TealServerTest` cases unchanged.

## Comments

**2026-12-06: implemented** (branch `doc-comments`) as listed, in `docs.markdown`.
- Sections carry a `Place` (deprecated / section / paragraph / trailer); `@retval` joins Returns with its value
  as the name. A comment's own markdown fences pass through untouched (no commands inside).
- Verified: `docs_test.tl` markdown cases (every command, continuation, blank line ending a command, code
  blocks, inline commands, emails, unknown commands) and a hover case; flexmark render checked as in 02.
- Not tried in the IDE yet.
