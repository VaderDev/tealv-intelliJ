# Issue tracker: Local Markdown

Issues and specs for this repo live as markdown files in `.scratch/`. Existing efforts:
`teal-plugin` (wayfinder map, MVP), `highlighting`, `teal-port`, `navigation`, `formatting` (map),
`doc-comments`, `debugging` (wayfinder map). Read a finished one before writing a new spec; they
are the house style. `.scratch/TODO.md` is the cross-effort hand-off: what is next, known gaps.

## Layout

- One effort per directory: `.scratch/<feature-slug>/`
- Spec: `.scratch/<feature-slug>/spec.md`
- Tickets: one file each, `.scratch/<feature-slug>/issues/<NN>-<slug>.md`, numbered from `01`;
  never a single combined tickets file
- Throwaway probes: `.scratch/<feature-slug>/prototypes/<name>/`, with a README opening on
  `THROWAWAY` and the findings dated at the bottom

## Spec shape

```
# Spec: <short title>

Status: ready for a build session.   (later: done (all issues resolved).)
Glossary in CONTEXT.md (**term**, **term**). Decision recorded in ADR NNNN.

## Problem
## Goal
## Decisions (settled, don't re-open)
## Issues
1. [01: Title](issues/01-slug.md)
2. [02: Title](issues/02-slug.md) (blocked by 01)
```

## Ticket shape

Header lines, then sections:

```
Type: task            (task / prototype / research / grilling)
Status: ready-for-agent
Blocked by: 01, 02    (omit when unblocked)

## What                              - the change, linking the spec
## Decisions (settled, don't re-open)
## Verify                            - concrete checks: fixtures, real-project positions, IDE steps
## Acceptance (every issue)          - `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean;
                                       existing TealServerTest cases unchanged unless justified
## Comments
```

Wayfinder tickets (`prototype`, `grilling`, `research`) carry `## Question` and later `## Answer`
in place of What/Decisions/Verify.

## Status values

The triage roles from `triage-labels.md`, plus `claimed` (work started) and `resolved` (done).

## Working a ticket

- Claim: set `Status: claimed` before starting.
- Done: append a dated entry under `## Comments` (`**2026-10-25: implemented.**`, then bullets:
  what changed, what was verified and how, what was **not** verified, e.g. "Not tried in the IDE
  yet"). Set `Status: resolved`. When the last ticket closes, set the spec to
  `Status: done (all issues resolved).`
- Commit the ticket update together with the code that resolves it.
- Glossary drift found on the way (a term renamed or sharpened) goes into `CONTEXT.md` in the
  same commit.

## When a skill says "publish to the issue tracker"

Create a new file under `.scratch/<feature-slug>/` (creating the directory if needed).

## When a skill says "fetch the relevant ticket"

Read the file at the referenced path. The user will normally pass the path or the issue number directly.

## Wayfinding operations

Used by `/wayfinder`. The **map** is a file with one **child** file per ticket.

- **Map**: `.scratch/<effort>/map.md` (the Notes / Decisions-so-far / Fog body).
- **Child ticket**: `.scratch/<effort>/issues/NN-<slug>.md`, numbered from `01`, with the question in the body. A `Type:` line records the ticket type (`research`/`prototype`/`grilling`/`task`); a `Status:` line records `claimed`/`resolved`.
- **Blocking**: a `Blocked by: NN, NN` line near the top. A ticket is unblocked when every file it lists is `resolved`.
- **Frontier**: scan `.scratch/<effort>/issues/` for files that are open, unblocked, and unclaimed; first by number wins.
- **Claim**: set `Status: claimed` and save before any work.
- **Resolve**: append the answer under an `## Answer` heading, set `Status: resolved`, then append a context pointer (gist + link) to the map's Decisions-so-far in `map.md`.
