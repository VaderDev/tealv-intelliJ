Type: task
Status: resolved

## What

A "Teal" debug session whose connect to the host's emmy_core is refused (host still starting, port not open yet)
tries again until the configuration's wait ends, instead of ending at once. Built with
[07](07-attach-error-messages.md): the final failure gets its message. Replaces [06](06-wait-for-host-port.md).

- emmylua_dap 0.5.0 makes one `TcpStream::connect` per `launch` request and changes no state when it fails
  (`handler/launch_request.rs`), so the same adapter process takes `launch` again. `HostClient` hands LSP4IJ an
  adapter proxy whose `launch` goes through `Retry`; every other request passes unchanged.
- New field **Wait for the host** (seconds, default 10, 0 = one attempt) on the "Teal" configuration.
- Console: "Waiting for the host application at 127.0.0.1:9966 (up to 10 s)..." on the first refusal, "Attached
  after 3.4 s." when a retry got through. Stop cancels the waiting.

## Decisions (settled, don't re-open)

- Retry only a **refused** connect (user, 2026-12-07, from the TODO): nothing listened, so emmy_core never saw the
  attempt; the spec's "never a test connection" holds. A timeout (emmylua_dap's 5 s) or anything else ends at once.
- **A field, default 10 s** (user, 2026-12-07): long enough values cover a CLion compound whose host builds before
  it runs. Ticket 06 (polling the socket table) is superseded: wontfix.
- 250 ms between attempts; no attempt starts after the wait.
- **The wait is an IDE setting, overridable per configuration** (user, 2026-12-09): Settings | Languages &
  Frameworks | Teal, Debugger, holds it; a configuration ticks "Use IDE settings" by default and may set its own.
  Either side can wait **until stopped**. One place to edit, a host that builds first still gets its own.

## Verify

- `RetryTest`: retried until success, nothing after the window, window 0, non-retryable failure, cancel.
- `HostConnectionErrorTest`: only `launch` replaced on the proxy.
- User, CLion: Debug, then start the host within 10 s: attaches, "Attached after ..."; Stop while waiting ends
  quietly; a compound of `hello --debug` (CMake) and "Teal" with a wait covering the build stops on the first
  breakpoint.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean.

## Comments

**2026-12-07: implemented.**
- `Retry` (`com.vaderdev.teal`, beside `Debouncer`, same injected clock and scheduler): repeats an async attempt
  while failures are retryable, none started after the window; cancelling stops it. `scheduleOnPool` moved to
  `Scheduling.kt` for both.
- `HostClient.createLauncher` hands LSP4IJ an `AttachingLauncher` whose proxy (`withLaunch`) sends `launch` through
  `Retry`. A `java.lang.reflect.Proxy`, not Kotlin's `by`: that skips Java default methods, and all of
  `IDebugProtocolServer`'s are (the first try failed `threads()` in the test).
- `WireTap` + `tapping()`: `BreakpointMover` and the connection watch (07) share the launcher's wrapper; the first
  tap sits nearest the wire, LSP4IJ's trace nearer still. Replaces `BreakpointMover.wrapping`.
- "Wait for the host" (`TealDebugOptions.waitSeconds`, `HostEndpoint.waitSeconds`, editor row, negative refused by
  the configuration check). README step 3; the "adapter connects once" limit is gone. Spec "Order" decision amended.
- Verified here: `RetryTest` (6), `HostConnectionErrorTest` proxy case, `WireTapTest`, option test;
  `./gradlew test buildPlugin compileTeal` passes, 190 tests, none skipped.
- **Not verified:** a real emmylua_dap answering repeated `launch` requests (read in its source, not run: the sandbox
  refuses it), and everything in the IDE (Verify, User steps).

**2026-12-09: wait moved to the IDE settings, until stopped added.**
- `Retry` takes a null window: retries until cancelled. `HostEndpoint.waitSeconds` null = until stopped;
  `describeWait` words it for the console and the editor ("up to 10 s", "until stopped").
- `TealSettings.hostWaitSeconds` / `hostWaitUntilStopped` (Settings | Teal, Debugger group);
  `TealDebugOptions.useIdeWait` (default true) over its own `waitSeconds` / `waitUntilStopped`, kept while unused;
  `endpoint(ideWait)` resolves the two. The editor's checkbox shows the IDE value: "Use IDE settings (up to 10 s)".
- Existing configurations follow the IDE wait now, a custom one too (unreleased, no migration).
- Settings | Teal Apply restarts the servers only when the interpreter or tl library changed.
- Verified here: `./gradlew test buildPlugin` passes, 226 tests, none skipped. **Not verified:** both screens and
  an until-stopped wait in the IDE.
