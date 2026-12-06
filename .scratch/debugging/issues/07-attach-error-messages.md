Type: task
Status: ready-for-agent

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
