Type: task
Status: resolved

## What

Make a failed or broken attach read like an instruction, not a stack of exceptions. Two cases from the user's CLion
run of ticket 04 (items 1, 5 and 6 in its Comments).

**Attach fails.** Today:

```
Launching 'Teal'
java.util.concurrent.ExecutionException: com.intellij.execution.ExecutionException: Could not attach to the host application at 127.0.0.1:9966. Start it first, so that its emmy_core listens there and waits. emmylua_dap: Failed to connect to debugger: IO Error: No connection could be made because the target machine actively refused it. (os error 10061)
Disconnected successfully from the debug server.

Process finished with exit code 0
```

- The exception class names leak: LSP4IJ prints `getMessage()` of what `awaitWithCheckCanceled` throws and unwraps
  one level only, so our `ExecutionException` from `HostClient.connectToServer` arrives wrapped twice. Read
  `DAPDebugProcess` (the catch around `connectToServer`) and `ProgressIndicatorUtils.awaitWithCheckCanceled` in the
  pinned 0.21.0 and in the user's LSP4IJ, then choose what to complete the future with (or print the text to the
  session console ourselves and fail with a short message).
- Say what happened in plain words, by kind, from emmylua_dap's text: refused (`os error 10061`, `ECONNREFUSED`,
  "refused") -> "Nothing listens on 127.0.0.1:9966. Start the host application with its debugger enabled, so it
  waits for the IDE, then debug again."; timeout ("timeout") -> "127.0.0.1:9966 did not answer within 5 s"; anything
  else -> a short line plus emmylua_dap's own text on the next line.
- "Disconnected successfully from the debug server." and "Process finished with exit code 0" are LSP4IJ's; see
  whether they can be avoided for a session that never started, else leave them.

**Host dies mid-session** (killed while stopped at a breakpoint). Today the session stays open, and every step
prints `Cannot step over: IO Error: An existing connection was forcibly closed by the remote host. (os error
10054)`. The user can live with it; lower priority. emmylua_dap apparently sends no `terminated` event when the emmy
connection drops. Options: end the session from `HostClient` on such an error; report upstream (emmylua_dap).

## Decisions (settled, don't re-open)

- Wording is the user's call when implementing: show the proposed messages first.
- No connection probe before the attach (spec: emmy_core would take it for the IDE).

## Verify

- Unit test for the kind detection on captured emmylua_dap texts (Windows 10061/10054, Linux/macOS ECONNREFUSED).
- User, CLion: host not running, wrong port, host killed while stopped.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean.

## Comments

**2026-12-07: implemented, with [10](10-retry-the-attach.md) (attach retry).** Wording shown and approved first (user).
- Why the class names leaked: IntelliJ's `awaitWithCheckCanceled` (2024.2, read in bytecode) rethrows the whole
  `j.u.c.ExecutionException` inside a `RuntimeException`, so `java.util.concurrent.ExecutionException:` prefixes any
  failure, whatever the future fails with. So `HostClient` prints the message itself (red) and ends the future with a
  `CancellationException`, which LSP4IJ 0.21.0 and current `main` take as a quiet stop.
- Messages by kind (`HostConnectionError` reads emmylua_dap's text): refused -> "Nothing listens on 127.0.0.1:9966.
  Start the host application with its debugger enabled, so it waits for the IDE, then debug again."; timeout ->
  "127.0.0.1:9966 did not answer within 5 s. Check the host address and that no firewall drops the connection.";
  else "Could not attach to the host application at 127.0.0.1:9966." plus "emmylua_dap: <its text>" on the next line.
- "Disconnected successfully from the debug server." stays: LSP4IJ's `stop()` prints it unconditionally. "Process
  finished with exit code 0" is the adapter process ending; left too.
- Host dies mid-session: emmylua_dap 0.5.0 sends `terminated` when the host closes the connection cleanly, nothing
  when the read fails (`context/debugger/mod.rs`, reader task; a killed host on Windows resets it). A `WireTap` on
  `HostClient` ends the session on the first response error saying the connection is gone (10054, 10053, reset,
  broken pipe, "not connected"), printing "The host application at 127.0.0.1:9966 closed the connection." and
  calling `terminated(null)` in place of the missing event. Upstream fix would be one line there (send `Terminated`
  on `Err` too); not reported.
- Verified here: `HostConnectionErrorTest` (captured texts for Windows 10061/10054/10053, Linux 111/104/32, macOS 61,
  emmylua_dap's timeout and "not connected"; the three messages). `./gradlew test buildPlugin compileTeal` passes,
  190 tests, none skipped.
- **Not verified:** anything in a running IDE (sandbox has no IDE, refuses emmylua_dap). User, CLion: host not
  running, wrong port, host killed while stopped at a breakpoint (expect one "Cannot step ..." line, then the
  closed-connection line and the session ending).
