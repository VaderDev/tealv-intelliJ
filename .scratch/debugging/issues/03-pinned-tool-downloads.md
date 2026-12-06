Type: task
Status: resolved

## What

A generic, self-sufficient component that turns a pinned release asset into a local folder: download through the
IDE's `HttpRequests`, check SHA-256, extract (zip, tar.gz) into a temp folder, rename into the cache, return the
folder; a second call finds it and does nothing. See [spec.md](../spec.md) (fetched on first Debug, pinned version,
cache).

Two users: emmylua_dap (ticket 04) and the planned tl version download (`.scratch/TODO.md`, Then 1), which fetches
`tl.lua` with a version chosen at runtime and no hash known in advance. Design for both now: the checksum is part of
the asset description, optional only for that second user; the emmylua_dap pins live with ticket 04, not here.

Also: the IDE's OS and CPU as a platform key, for picking the asset.

## Decisions (settled, don't re-open)

- Spec decisions above; the cache root is `PathManager.getSystemPath()/teal/`.
- Concurrent callers (two sessions started at once) must not corrupt the cache: lock per target folder; the rename
  makes the result atomic.
- A checksum mismatch deletes the download and fails with expected vs actual hash and the URL.
- Progress goes to the `ProgressIndicator` the caller passes (LSP4IJ's installer hands one over).
- Executable bit kept on extraction (tar mode bits; zip on Unix: set it for the named executable).
- No retries, no mirrors.

## Verify

- Unit tests with a local HTTP server (`com.sun.net.httpserver`): fresh download + extract, cache hit without a
  request, checksum mismatch leaves nothing behind, zip and tar.gz, an interrupted download leaves no folder.
- Platform key on this container (linux-x64); the Windows key checked by the user's Windows test run.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean.
- Existing `TealServerTest` cases unchanged unless justified in Comments.

## Comments

**2026-12-06: implemented.**
- `download/ToolCache.kt`: `fetch(asset, name, indicator)` downloads with `HttpRequests` (`productNameAsUserAgent`,
  progress on the indicator), checks SHA-256 (`DigestUtil`), unpacks with the platform's `Decompressor` (zip with
  `withZipExtensions()` for Unix modes; tar.gz through `GZIPInputStream`; a plain file kept under its URL's last
  segment), marks `executables`, then renames `.partial/<name>-<uuid>/content` to `<root>/<name>`. `find(name)` and
  `folder(name)` for checks without a download (LSP4IJ's `checkServerInstalled`). `ToolCache.default` is
  `<IDE system dir>/teal`.
- Lock per absolute target folder, shared by all instances; leftovers of a killed fetch of the same name are
  discarded under it. A folder placed by hand (offline) is used as is and wins over a concurrent download.
- Failures are `ToolDownloadException` (an `IOException`) naming the URL and the target folder, or for a mismatch,
  both hashes and the URL. Cancelling the indicator throws `ProcessCanceledException`; staging is removed either way.
- `download/ReleaseAsset.kt` (URL, optional SHA-256, ZIP / TAR_GZ / FILE, executables), `download/Platform.kt`
  (OS from `os.name`, CPU from the platform's `CpuArch`). Asset naming per upstream stays with its user (ticket 04).
- Verified: `ToolCacheTest`, 12 cases against a local `com.sun.net.httpserver` (zip, tar.gz modes, plain file
  without hash, cache hit across instances, checksum mismatch, truncated download, 404, hand-placed folder, stale
  partials, four concurrent fetches -> one request). `./gradlew test buildPlugin` passes on Linux, 108 tests, none
  skipped (63 server tests).
- **Not verified:** Windows (atomic directory rename, no POSIX modes), HTTPS against the real GitHub release URLs
  through `HttpRequests` inside a running IDE (proxy, IDE trust store), progress display. Ticket 04's IDE run covers
  them.
