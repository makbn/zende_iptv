# Xion feedback — Zende outage, 2026-09-27

Zende (Next.js IPTV app) runs under Xion on macOS (Apple Silicon) with the `relay`
sandbox profile, served on `127.0.0.1:8077` and exposed publicly through a Cloudflare
tunnel (the public domain). On 2026-09-27 the app was down for ~10 hours. This report
covers what happened, root causes, the fixes applied on our side, and what we'd like
Xion to change so this can't recur.

## Timeline

| Time (MDT) | Event |
| --- | --- |
| 13:00 | Zende stops mid-stream. Container stdout ends with normal request logs — no error, no shutdown message. |
| 13:00 → 22:37 | Site returns Cloudflare 502. `~/.xion/xion.sock` missing, no daemon process. |
| 22:38 | First restart attempt: daemon fails to boot (`UnsupportedClassVersionError`, class file 69 vs 65). |
| 22:40 | Daemon boots on JDK 25; Zende healthy on `127.0.0.1:8077`, but public site and `localhost:8077` hang. Daemon log shows `pthread_create failed (EAGAIN)` for `xion-port-proxy-pipe`. |
| 22:43 | Plain daemon restart reproduces the same wedge. `lsof` shows the port proxy connected to itself with 4,000+ fds. |
| 22:46 | Relaunched without `-p 8077:8077`. Local, `localhost` and public health all 200 (~0.2 s). |

## Root causes

### 1. Daemon died with the shell that started it

`xion daemon start` runs in the foreground. It had been launched from an IDE agent shell;
when that shell was torn down, the daemon and every container (Zende) were killed with
it. Nothing supervised the daemon, so it stayed down, and the stale socket was left behind.

### 2. Launcher honoured an unrelated `JAVA_HOME`

`bin/xion` used `${JAVA_HOME:-<jdk25>}`. The restarting shell had `JAVA_HOME` set to JDK 21
(needed for Android/Gradle builds), so the daemon crashed on startup with
`UnsupportedClassVersionError` (Xion is compiled for Java 25).

### 3. Port proxy forwarded into itself (the wedge)

With `--sandbox-profile=relay` the container shares the host network, so Next.js binds
`127.0.0.1:8077` directly. We were also passing `-p 8077:8077`, which made the daemon open
a dual-stack listener on `*:8077` forwarding to `127.0.0.1:8077`.

Cloudflare's tunnel was retrying continuously. Its connections arrived **before** Next.js
had bound `127.0.0.1:8077`, so the only listener for that address was the proxy's own
wildcard socket. The proxy dialled `127.0.0.1:8077`, accepted its own connection (as
`[::127.0.0.1]`), dialled again, and so on — spawning two pipe threads per hop until
`pthread_create` returned `EAGAIN`. After that the proxy accepted connections but could
never pipe them, so every request through `localhost`/`::1` (the tunnel's path) hung,
even once Next.js was up and healthy on IPv4.

Evidence:

```
java  81u    IPv6  TCP *:8077 (LISTEN)
java  4154u  IPv6  TCP [::127.0.0.1]:8077->[::127.0.0.1]:54737 (CLOSED)
node  12u    IPv4  TCP 127.0.0.1:8077 (LISTEN)

[3.352s][warning][os,thread] Failed to start the native thread for java.lang.Thread "xion-port-proxy-pipe"
```

## Fixes applied (Zende side)

1. **Removed `-p 8077:8077`** from `scripts/run-zende-xion.sh`. Relay mode doesn't need a
   publish; Next.js listens on the host loopback itself. No proxy hop, no loop.
2. **Pinned the daemon JDK**: `xion/bin/xion` now uses `XION_JAVA_HOME` (default Temurin 25)
   and ignores an inherited `JAVA_HOME`.
3. **Detached daemon start**: `run-zende-xion.sh` starts the daemon in a new session with a
   double fork (`setsid` + subshell), so it is reparented to launchd and survives the
   terminal/agent shell that launched it. Readiness is checked via `xion ps` instead of
   the mere existence of the socket file.
4. **Watchdog**: `scripts/zende-xion-watchdog.sh` + LaunchAgent
   `com.zende.watchdog` checks `/api/health` every 60 s and relaunches after two
   consecutive failures. Pending: macOS TCC blocks launchd jobs from reading the external
   volume the project lives on (`Operation not permitted`) until `/bin/bash` is granted
   Full Disk Access.

## Requests for Xion

### P0

- **Reject or warn on self-forwarding publishes.** If a `-p HOST:CONTAINER` target resolves
  to an address/port the proxy itself is listening on (always the case for `relay`/host
  networking with equal ports), refuse the run or skip the publish with a clear warning.
- **Loop protection in `PortProxy`.** Detect connections whose peer is the proxy's own
  outbound socket (or cap hop depth) and drop them instead of recursing.
- **Bounded proxy concurrency.** Use a bounded worker pool / virtual threads with a
  connection cap, and back-pressure (refuse/RST) when saturated. Today one burst exhausts
  native threads and the proxy never recovers without a daemon restart.
- **Don't publish before the target is listening.** Either delay binding the host port
  until the container port accepts connections, or return RST (not an accept-then-hang)
  while the upstream is unavailable.

### P1

- **Supervised daemon out of the box**: `xion daemon install` that writes a launchd agent
  (KeepAlive, log path, stale-socket cleanup), plus `xion daemon start --detach`.
  Foreground-only start makes the daemon's lifetime depend on whatever shell ran it.
- **Container restart policies** (`--restart unless-stopped|on-failure`) and re-adopting
  or restarting containers when the daemon comes back.
- **Launcher JDK isolation**: ship `bin/xion` using `XION_JAVA_HOME` or a bundled runtime,
  and print a clear "Xion needs Java 25, found N at PATH" error instead of a stack trace.
- **Health surfacing**: `xion ps` should show a proxy state (e.g. `UNHEALTHY: thread
  exhaustion`) and `xion logs` should include daemon-side proxy errors for the container.

### P2

- **Document TCC for external volumes**: launchd-started daemons can't read projects on
  external disks without Full Disk Access; `xion doctor` could detect and explain this.
- **Stale socket handling**: detect a dead `xion.sock` on start and remove it automatically.
