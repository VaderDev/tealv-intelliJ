# Domain Docs

How the engineering skills should consume this repo's domain documentation when exploring the codebase.

## Before exploring, read these

- **`CONTEXT.md`** at the repo root: the glossary. Single context; no `CONTEXT-MAP.md`.
- **`docs/adr/`**: read the ADRs touching the area you're about to work in.
  - [0001](../adr/0001-lsp-client-architecture-for-teal-plugin.md) - LSP-client architecture.
    Ten amendments since: Find Usages proxy, proxy as gap-filler, own Teal server replaces
    teal-language-server (proxy retired), semantic highlighting over the TextMate route,
    debugging through LSP4IJ's DAP client, then the env following the disk (saves rebuild
    only for changed modules, watched files, open documents as module sources), checks
    deferred to the next message, and the project index. Read to the end; the early body
    describes a setup that no longer exists.
  - [0002](../adr/0002-teal-server-written-in-teal.md) - the server is Teal. Its amendment
    replaces the body's cyan build and `tl` pin: `tl` is vendored in `third_party/tl/`,
    `scripts/teal-build.lua` compiles, nothing needs LuaRocks.

## Recording decisions

- A decision that refines an existing ADR's choice goes in as a numbered amendment appended
  to that ADR (`**Fifth amendment: ...**`), with its rejected alternatives and consequences.
  A new ADR is for a decision with its own subject (0002: the server's implementation language).
- Specs in `.scratch/` link the ADR or amendment their decisions rest on.

## Use the glossary's vocabulary

When your output names a domain concept (in an issue title, a refactor proposal, a hypothesis, a test name), use the term as defined in `CONTEXT.md`. Don't drift to synonyms the glossary explicitly avoids: "Teal server", not "the LSP" or "teal-language-server"; "companion plugin", not "the plugin"; "method body", not "implementation".

If the concept you need isn't in the glossary yet, that's a signal: either you're inventing language the project doesn't use (reconsider) or there's a real gap (note it for `/domain-modeling`).

## Flag ADR conflicts

If your output contradicts an existing ADR, surface it explicitly rather than silently overriding:

> _Contradicts ADR 0001's third amendment (single `tl` env, rebuilt on save), but worth reopening because…_
