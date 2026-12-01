# `com.sohu.cache.server.data`

Module: `cachecloud-web` · Parsers and model for the nmon output collected from each machine, plus the OS type model used to pick an nmon binary.

## Purpose
`Server.parse(line, null)` is called for every line of the remote `cat /tmp/nmon.old.log` performed by `com.sohu.cache.server.ServerStatusCollector`; it extracts the snapshot timestamp and host facts, then delegates to one `LineParser` per metric group (`CPU`, `Memory`, `Load`, `Net`, `Disk`, `Connection`). The resulting `Server` is what `ServerStatusDao.saveServerStat` / `saveAndUpdateServerInfo` read via OGNL (`server.cpu.user`, `server.mem.total`, `server.disk.space`, ...). `OSInfo` / `OS` are not nmon-related: they model the raw `uname`/`/etc/issue` strings and the parsed distribution used by `NMONService`.

## Key classes
| Class | Role |
|---|---|
| `LineParser` | `void parse(String line, String timeKey)` — one nmon line at a time; `timeKey` is the `T0001`-style sample id of the current snapshot. |
| `Server` | Aggregate and entry point. Recognises `ZZZZ,T0001,HH:mm:ss,dd-MMM-yyyy` (sets `timeKey`, `collectTime`), `AAA,<key>,<value>` header lines (`host`, `version` → `nmon`, `cpus`, `OS` → `kernel`), `BBBP,<n>,/proc/cpuinfo,"model name ..."` (→ `cpuModel`), and the `ulimit -n` / `ulimit -u` output lines (→ `ulimit` as `f,<n>;p,<n>;`). Then forwards every line to the six metric parsers. `getTime()` is `HHmm`. |
| `CPU` | `CPU001..`/`CPU_ALL,<timeKey>,user,sys,wait,idle` rows: `getAllUsage()` for the totals, `getExt()` = per-CPU `name,user,sys,wait;` (the `c_ext` column). |
| `Memory` | `MEM,<timeKey>,...` row → total, swap, totalFree, swapFree, cache, buffer (MB). |
| `Load` | `BBBP,<n>,uptime,"... load average: a, b, c"` → load1/5/15. |
| `Net` | Two-pass: the `NET,Network I/O ...` header line records the column index of every `ethX-read-KB/s` / `ethX-write-KB/s` column; the data row fills them. `nin`/`nout` sum `eth*` only (`lo` ignored); `ninDetail`/`noutDetail` = `eth0,<v>;`. |
| `Disk` | `DISKBUSY`/`DISKREAD`/`DISKWRITE`/`DISKXFER` header+data rows per device, plus `BBBP,<n>,/bin/df-m,"..."` lines for partition space usage. `getRead/Write/Iops/Busy` sum whole disks only (device names not ending in a digit, so partitions such as `xvda1` are skipped); `getExt()` and `getSpace()` are the `d_ext` / `dspace` strings. `DISKBSIZE` rows are ignored (no enum value). |
| `Connection` | `TCP: inuse N orphan N tw N ...` (from `/proc/net/sockstat`) → `established` (= `inuse`), `orphan`, `timeWait`. |
| `OSInfo` | Raw `uname` and `issue` strings, and the enums used for nmon binary selection: `OSType` (only `LINUX`), `DistributionType` (`nmonName`, `distSign` matched with `contains`, allowed `versions`), `DistributionVersion`, `ProcessorArchitecture` (`X86_64`, `X86`, `UNKONW`). |
| `OS` | Result of `com.sohu.cache.util.OSFactory`: `osType`, `distributionType`, `distributionVersion`, `processorArchitecture`; `NMONFileFactory` builds its key from it. |

## How it's wired
Plain POJOs, no Spring annotations. `Server` instantiates the six metric parsers in its constructor; `ServerStatusCollector` creates a fresh `Server` per collection and sets `ip` before parsing. Persistence is `insert ignore into server_stat (...)` keyed on (`ip`, `cdate`, `ctime`) and `insert ... on duplicate key update` into `server`, both in `resources/mapper/ServerStatusDao.xml`, called through `com.sohu.cache.web.service.ServerDataService`.

## Dependencies
- Uses: `org.apache.commons.lang.math.NumberUtils`.
- Used by: `com.sohu.cache.server.ServerStatusCollector` (parser entry), `com.sohu.cache.web.service.impl.ServerDataServiceImpl` and `com.sohu.cache.dao.ServerStatusDao` (`Server` as parameter type), `com.sohu.cache.util.OSFactory` / `NMONFileFactory` and `com.sohu.cache.server.nmon.NMONService` (`OS`, `OSInfo`).

## Notes
- Order-sensitive, stateful parsing: the `ZZZZ` line must come before the `T0001` data rows (it sets `timeKey`; rows of other samples are skipped), and `Net` / `Disk` need their header line before the data line. `Server.parse` splits on `,` and `Memory` / `Net` index `items[1]` without a length check, so a stray line with that prefix would throw; `SSHTemplate.processStream` catches per-line exceptions, logs `err line:<line>` and keeps going, so only that line is lost.
- Lines no parser understands are silently ignored (nmon files contain many more sections than the ones read here).
- `Server.dist` is never set by parsing; the `server.dist` column is filled separately by `saveServerInfo(ip, issue)`. `Server.main(...)` is a leftover scratch `main` that only formats a sample timestamp.
- `ulimit` is stored as the compact string `f,<open files>;p,<max user processes>;` (column `server.ulimit`); zero values are dropped.
- `Net` only counts columns whose header starts with `eth`, so NICs named e.g. `ens33` or `em1` contribute 0. `Connection` accepts any line starting with `TCP`; the remote `grep TCP /proc/net/sockstat` captures both the `TCP:` and the `TCP6:` line, and the latter (parsed last) overwrites the former.
- `OSInfo.DistributionType.findByContains` iterates in declaration order, so an `/etc/issue` containing both e.g. `red hat` and `centos` resolves to `REDHAT`; the `LINUX`/`LINUX_OLD` generic entries have `distSign` `@@linux@@`/`@@linux_old@@` that never match a real issue string and are only reachable as fallbacks.
