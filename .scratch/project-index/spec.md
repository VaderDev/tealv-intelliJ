# Spec: project index

Status: done (all issues resolved).
Glossary in [CONTEXT.md](../../CONTEXT.md) (**project index**, **workspace**, **missing-require quick fix**).
Decision recorded in ADR 0001, tenth amendment.

## Problem

Every missing-require quick fix and every Find Usages/rename scan walked the workspace with `find`/`dir` and
read every file, about 45 ms per request in this repo before any checking, more on a bigger project. Workspace
symbols (`workspace/symbol`) and an extended quick fix (global functions and variables) would each add a third
and fourth walk, and the quick fix's line patterns can't tell what workspace symbols need.

## Goal

One cached view of the workspace that answers "which files mention this name" and "what does this file declare"
without touching the disk, kept current by what the client already reports.

## Decisions (settled, don't re-open)

- **Entry per file:** its words (every `[%w_]+` run of its text, comments and strings included; the scan's
  whole-word `find` agrees) and its declarations. A declaration: `name`, `kind` (`record`, `interface`, `enum`,
  `type`, `function`, `variable`), `global`, `container` (the table of `function Player:update()`, `"a.b"` for
  `function a.b.c()`), and the name's position. `local type T = record` counts as a record.
- **Top-level statements only.** Nested types and record fields are left for workspace symbols to add.
- **Built on first use**, not at startup: walk, read, words. This repo (29 files, 720 KB): about 90 ms, 35 ms of
  it the `find` spawn; a warm lookup 0.02 ms. Declarations parse per file on first ask (all of this repo's: about
  180 ms, mostly `tl.tl`); the quick fix parses only the files that mention the name.
- **Text source:** an open document's editor text, else the file on disk.
- **Kept current by reports:** document open, edit and close; every watched change. A non-`.tl` path inside the
  workspace's folders may be a folder created or deleted with its files: the next use walks again, keeping
  what it knew of files still there. Registration gains `**/*` with kind create|delete, since LSP4IJ matches a
  folder event by the folder's own path.
- **No watching, no cache:** a client without `didChangeWatchedFiles` dynamic registration gets a walk and a
  read per use, as before.

## Issues

1. [01: Project index](issues/01-project-index.md)
