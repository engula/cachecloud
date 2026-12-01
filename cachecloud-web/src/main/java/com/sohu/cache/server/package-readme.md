# `com.sohu.cache.server`

Module: `cachecloud-web` · Host-level (non-Redis) monitoring: collects OS/CPU/memory/disk/network/TCP statistics of every registered machine with nmon over SSH and persists them.

## Purpose
"Server data" is the machine-level metric stream shown on the host detail pages (`ServerController`), distinct from the Redis-instance stats collected by `com.sohu.cache.redis` and from the lightweight `machine_statistics` collected by `com.sohu.cache.machine`. This package owns the single collector that, for one machine, reads the nmon snapshot produced by the previous run, parses it, stores it, and starts the next nmon snapshot. `data/` holds the parsers/model for the nmon output; `nmon/` holds the remote-side nmon handling (detection and deployment of the nmon binary).

## Key classes
| Class | Role |
|---|---|
| `ServerStatusCollector` | `@Component`. `asyncFetchServerStatus(ip)` submits to the `machine-ssh-pool` (`AsyncThreadPoolFactory.MACHINE_POOL`) a `KeyCallable` that runs `fetchServerStatus(ip)`: one `SSHTemplate.execute(ip, callback)` session that (1) `collectServerStatus` — runs `COLLECT_SERVER_STATUS`, feeds each output line to `com.sohu.cache.server.data.Server.parse`, then `ServerDataService.saveAndUpdateServerInfo` (upsert into `server`) and `saveServerStat` (`insert ignore` into `server_stat`); (2) `NMONService.start(ip, session)` — starts the *next* snapshot; (3) `saveServerStatus` — stores the OS `dist` when step 2 returned an `OSInfo`. |

Sub-packages: `com.sohu.cache.server.data` (nmon line parsers and OS model), `com.sohu.cache.server.nmon` (`NMONService`).

## How it's wired
Picked up by component scan; `@Autowired` fields `NMONService`, `SSHTemplate` (`com.sohu.cache.ssh`), `ServerDataService` (`com.sohu.cache.web.service`), `AsyncService`; `@PostConstruct` registers `MACHINE_POOL` (256/512 threads, queue 2048). The public setters (`setNmonService`, ...) are unused leftovers — no XML references the bean. It is not a Quartz job: the only caller is `com.sohu.cache.schedule.brevity.impl` (`MACHINE_NMON` tasks, every 5 minutes per available machine, dispatched by `DispatcherBrevityScheduleJob`).

## Dependencies
- Uses: `SSHTemplate` single-arg `execute(ip, callback)` → `ConstUtils.SSH_PORT_DEFAULT` / `USERNAME` / `PASSWORD` / `SSH_AUTH_TYPE`; `ServerDataService` → `ServerStatusDao` (MyBatis) → tables `server` (PK `ip`: host, nmon, cpus, cpu_model, kernel, ulimit, dist) and `server_stat` (PK `ip`,`cdate`,`ctime`; one row per machine per minute); `AsyncService` / `KeyCallable` (`com.sohu.cache.async`).
- Used by: `com.sohu.cache.schedule.brevity.impl.BrevitySchedulerImpl` and `BrevitySchedulerImpl_Original`.

## Notes
- Remote contract (all paths are constants of `NMONService`): the previous run's nmon output is `/tmp/nmon.log`; `COLLECT_SERVER_STATUS` appends `/tmp/sock.log` (the `TCP` lines of `/proc/net/sockstat`) and `/tmp/ulimit.log` (`ulimit -n -u`) to it, moves it to `/tmp/nmon.old.log` and prints it. Then `START_SERVER_COLLECT` runs `nmon -F /tmp/nmon.log -s0 -c1` and regenerates the two side files for the *next* run. So a stored row is always one run behind.
- First run on a machine (no `/tmp/nmon.log` yet): `mv` fails, nothing is printed, `Server` has no `ZZZZ` timestamp, so both `server` and `server_stat` writes are skipped by the null-checks in `ServerDataServiceImpl`; only `NMONService.start` has an effect (it creates the snapshot for the next run, or deploys nmon).
- `dist` is written only when nmon had to be (re)deployed: `NMONService.start` returns `null` on success, so `saveServerInfo(ip, issue)` (raw first line of `/etc/issue`) never runs on the normal path.
- Retention: `server_stat` is pruned to 7 days by `com.sohu.cache.schedule.jobs.CleanupDayDimensionalityJob` (gated by `cachecloud.whether.schedule.clean.data`).
- The `executeCommand` contract matters here: a command that fails with text on stderr yields `isSuccess() == false` with `getExcetion() == null`, which is exactly the signal `NMONService.start` uses to decide that nmon is missing/broken.
