# `com.sohu.cache.server.nmon`

Module: `cachecloud-web` · Starts nmon on a target machine over an existing SSH session and, when nmon is missing or broken, detects the OS and pushes a matching nmon binary.

## Purpose
`ServerStatusCollector` (`com.sohu.cache.server`) calls into this package once per machine per collection to (a) launch `nmon -F /tmp/nmon.log -s0 -c1` for the next snapshot and (b) self-heal: if that launch fails without an exception, work out the distribution/architecture from `uname -a` and `/etc/issue`, pick a bundled nmon executable, `scp` it to `/opt/cachecloud/soft/nmon`. Touch it when adding OSes/architectures or changing the remote file layout.

## Key classes
| Class | Role |
|---|---|
| `NMONService` | `@Component`. `start(ip, session)` runs `START_SERVER_COLLECT`; on `!isSuccess() && getExcetion() == null` calls `initNmon`, which uses `getNMONVersion` (`nmon -V`), `getOSInfo` (`uname -a; cat /etc/issue` → `OSInfo`), `OSFactory` (`com.sohu.cache.util`) → `OS`, `NMONFileFactory.getNMONFile(os)` (`com.sohu.cache.util`) and `sendNMONToServer` (`mkdir -p` + `scpToFile`). Returns the `OSInfo` only on that repair path, `null` otherwise. |

## How it's wired
Component-scanned, injected into `ServerStatusCollector`. All remote paths/commands are `public static final` constants on the class: `NMON_DIR=/opt/cachecloud/soft/`, `NMON_FILE=<dir>nmon`, `NMON_LOG=/tmp/nmon.log`, `NMON_OLD_LOG=/tmp/nmon.old.log`, `SOCK_LOG=/tmp/sock.log`, `ULIMIT_LOG=/tmp/ulimit.log`, `OS_INFO_CMD`, `NMON_VERSION`, `START_SERVER_COLLECT`, `MK_NMON_DIR`. `ServerStatusCollector.COLLECT_SERVER_STATUS` is assembled from them.

## Dependencies
- Uses: `SSHTemplate.SSHSession` (`executeCommand`, `scpToFile` with default mode `0744`) — never opens its own connection; `com.sohu.cache.server.data.OS` / `OSInfo` (type model); `com.sohu.cache.util.OSFactory` and `com.sohu.cache.util.NMONFileFactory` (binary lookup).
- Used by: `com.sohu.cache.server.ServerStatusCollector` only.

## Notes
- Binary lookup: `NMONFileFactory` keys files as `<OSType>_<arch>_<nmonName><version>` (e.g. `linux_x86_64_centos7`), scanned from a directory resolved from JVM system property `nmon.dir`, else `<classes>/../../nmon` (exploded deployment) or `<war dir>/nmon`. The `system_config` key `cachecloud.nmon.dir` (seeded `/opt/cachecloud`) is **not read by any Java code** — `ConfigServiceImpl.reloadSystemConfig()` never copies it.
- The repository contains no `nmon/` directory at all (only this package and the two `util` classes are named after it). With an empty `nmonFileMap`, `getNMONFile` returns `null` for both the detected and the default `OS`, and `sendNMONToServer(ip, session, null)` throws an NPE at `nmonFile.getAbsolutePath()` after the `mkdir`; `SSHTemplate.execute` wraps it in an `SSHException`, which `fetchServerStatus` logs — so on a fresh checkout nmon is never deployed and machines without a pre-installed nmon never produce `server_stat` rows.
- `START_SERVER_COLLECT` chains with `;`, so the sockstat and ulimit files are refreshed even when nmon itself fails; `NMON_VERSION` is `[ -e nmon ] && nmon -V`, so "file absent" and "`-V` fails" both come back as `version == null` (no stdout) and lead to full OS detection, while a printed version means "binary present but the sampling run failed" and falls back to `OSFactory.getDefaultOS` (generic `linux_old` build, arch from `uname`).
- `OSFactory.getOS` matches the distribution by `issue.contains(distSign)` and the version by the first number in `/etc/issue` with dots removed (`7.2` → `72`), falling back to `DistributionType.LINUX_OLD` / `DEFAULT` when nothing matches; non-Linux `uname` yields `null` and nothing is sent.
- `getOSInfo` reads only the first two output lines (uname, first line of `/etc/issue`).
