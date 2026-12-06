Label: wayfinder:map
Status: done (2026-12-06; specified in [spec.md](spec.md))

## Destination

Code | Reformat Code (and maybe on-type indentation) works in `.tl` files, the answer coming from the Teal server
like every other feature (ADR 0001): no PSI, no IntelliJ formatting model of our own.

## Notes

- Today: the server advertises no `documentFormattingProvider`, so Reformat Code does nothing in `.tl`.
- LSP4IJ (0.21.0 here) already maps the LSP side onto the IDE: `LSPFormattingOnlyService` /
  `LSPFormattingAndRangeBothService` take Reformat Code (whole file, selection) once the server advertises
  `documentFormattingProvider` / `documentRangeFormattingProvider`; `textDocument/onTypeFormatting` has typed and
  Enter handlers. The request's `FormattingOptions` (`tabSize`, `insertSpaces`) come from the IDE code style, so
  indent settings need no setting of ours.
- Enter-indentation already has a client-side route: IntelliJ's TextMate support (`TextMateLineIndentProvider`)
  reads `indentationRules` from `language-configuration.json`. Ours (vendored from vscode-teal) misses `interface`
  and a `function` opened mid-line (`pcall(function()`). Untried in the IDE.
- `tl` has no formatter (CLI: `run`, `check`, `gen`). `tl.lex` keeps comments on tokens (`token.comments`), so a
  token-level pass sees everything in the file.

### Cerulean

[efredriksson/cerulean](https://github.com/efredriksson/cerulean), docs at
[efredriksson.github.io/cerulean](https://efredriksson.github.io/cerulean/print.html). Read on 2026-12-06 (HEAD
`80c256f`, 2026-11-15); not run, the sandbox refused to execute the downloaded code.

- Full structural formatter: own Teal parser forked from tl's (`parser.tl`, 4.6k lines; uses `tl.lex`), doc-algebra
  renderer, about 9.8k lines of Teal. MIT. Lua 5.1+ and LuaJIT in its CI, against the latest `tl` rock (no pin).
- Opinionated: reflows to `max_line_width` (88), double quotes, sorts top-level requires, collapses blank lines.
  Knobs: `indent_width`, `max_line_width`, `sort_requires` (CLI flags or a `cerulean` key in `tlconfig.lua`).
- Safe by construction: on a parse error, a render failure or a comment-count mismatch it returns the source
  unchanged. Skips files with a comment between tokens (`local --[[c]] x = 1`).
- In-process entry: `rewriter.rewrite(source, filename, opts)`. `lfs` (native) is used only by
  `file_discovery`, but `options` requires that module at load, so embedding needs a stub or a patch.
- No range formatting, no releases (rockspec `dev-1`), hobby project (5 stars). Its parser fork can lag `tl`'s syntax.

## Options

- A: Vendor Cerulean into the server (`third_party/cerulean/`, like `tl`) behind `textDocument/formatting`.
  Full reformat at once; we inherit its style and its parser lag, and own the vendoring.
- B: Own indent-only formatter in the server on `tl.lex` tokens: re-indent each line from block depth, trim trailing
  whitespace, keep line breaks and everything else. Small, idempotent, supports range and on-type
  (`end`, `until`, `}`, Enter) and follows the IDE's tab settings. Doesn't fix spacing or wrap lines.
- C: B now, A later as an opt-in "full reformat" once Cerulean has been probed on real code.
- Either way: the `indentationRules` fix is a cheap, separate edit (row in `CHANGES-vscode-teal.md`).

## Decisions so far

- [Spec](spec.md) (2026-12-06, user's choice): option B plus spacing rules (binary operators and `=`, commas,
  parentheses), in the server's own `format.tl`. Cerulean stays unprobed and unused.

## Fog

- What "auto formatting" should mean for the user: Reformat Code, indent while typing, or both?
- Does Cerulean's output on this repo's server (3-space indent) and on the user's `teal` repo look acceptable?
  Probe: run `rewriter.rewrite` with the vendored tl over `src/main/teal/*.tl` (needs the user's OK to run it).
