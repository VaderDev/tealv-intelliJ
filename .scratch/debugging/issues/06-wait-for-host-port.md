Type: task
Status: ready-for-agent
Blocked by: 04

## What

An option on the "Teal" run configuration: wait up to N seconds for something to listen on host:port before
starting emmylua_dap, so a CLion compound configuration (host application + Teal debug) starts both in one click,
like the reference repo's VS Code compound. See [spec.md](../spec.md) (Order: the host first).

## Decisions (settled, don't re-open)

- Never a test connection: emmy_core takes any connection for the IDE.
- No bind probe either (binding host:port to see whether it is taken): while held, it can make the host's own
  `tcpListen` fail.
- Read the socket table, as the reference repo's VS Code task does: `netstat -an -p TCP` (Windows), `/proc/net/tcp`
  and `tcp6` (Linux, no process), `netstat -an -p tcp` (macOS). Poll every 200 ms; the progress shows in the
  session's console; cancel stops waiting.
- Timeout reached: the same message as a failed connect.

## Verify

- Parser tests on captured `netstat` output (Windows, macOS) and `/proc/net/tcp` lines, IPv4 and IPv6, LISTEN vs
  other states.
- User, CLion: a compound of the CMake `hello --debug` configuration and "Teal" stops on the first breakpoint
  without manual ordering.

## Acceptance (every issue)

- `./gradlew test buildPlugin` passes, `./gradlew compileTeal` clean.

## Comments
