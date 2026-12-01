# `com.sohu.cache.machine.impl`

Module: `cachecloud-web` · Implementations of `MachineCenter` and `MachineDeployCenter`.

## Purpose
`MachineCenterImpl` is the host-side service behind deployment, migration and monitoring: it collects CPU/memory/load/disk/traffic over SSH into `machine_statistics` and the per-minute stats tables, raises memory alerts, allocates ports, pushes config files to hosts, and aggregates per-machine instance memory for the machine list pages. `MachineDeployCenterImpl` is the thin CRUD behind machine and machine-room management. Touch it when changing how host statistics are gathered or alerted on, how files reach hosts, or the k8s-aware directory layout.

## Key classes
| Class | Role |
|---|---|
| `MachineCenterImpl` | `@Service("machineCenter")`; implements `MachineCenter`. Registers `MACHINE_POOL` (`machine-ssh-pool`) with `AsyncService` in `@PostConstruct`. |
| `MachineDeployCenterImpl` | `@Service("machineDeployCenter")`; DAO-backed add/remove for machines and rooms, and updates/queries of `machine_relation` for pod sync. |

## How it's wired
Both are component-scanned `@Service` beans with `@Autowired` DAOs; no XML. `MachineCenterImpl` also injects `AsyncService`, `SSHService`, `RedisCenter`, `InstanceStatsCenter`, `AppAlertRecordService`, `EmailComponent`, `ReportDataComponent` and the `ForkJoinPool` bean from `com.sohu.cache.configuration.AsyncConfiguration`.

What `MachineCenterImpl` does, by concern:
- **Collect**: `collectMachineInfo(hostId, collectTime, ip)` runs `SSHUtil.getMachineInfo`, writes the metrics map (keys from `MachineConstant`, memory converted from KB to bytes) through `InstanceStatsCenter.saveStandardStats(..., ConstUtils.MACHINE)` into `standard_statistics` and `instance_minute_stats`, upserts `machine_statistics` with `max_memory`/`instance_count` from `instance_info` and `machine_memory = machine_info.mem * 1024`, then calls `reportDataComponent.reportMachineData`. `asyncCollectMachineInfo` wraps it in a `KeyCallable` on `machine-ssh-pool`; both are driven per minute by `BrevitySchedulerImpl` (`com.sohu.cache.schedule.brevity.impl`).
- **Monitor**: `monitorMachineStats` computes RSS memory usage from `instance_statistics`/`instance_info` (`InstanceStatsDao.getMachineMemByIp`) against `machine_info.mem`; above `ConstUtils.MEMORY_USAGE_RATIO_THRESHOLD` it records an `AlertTypeEnum.MACHINE_MEMORY_OVER_PRESET` alert and mails the admin via `EmailComponent`. CPU usage is parsed but not alerted on.
- **Ports**: `getAvailablePort` calls `PortGenerator`, then skips any port already present in `instance_info` (`getCountByIpAndPort`).
- **Files/processes**: `createRemoteFile` writes the content under `MachineProtocol.TMP_DIR` (`/tmp/cachecloud/<host>/`), `scp`s it with `SSHUtil.scpFileToRemote` into the conf dir and deletes the temp file; `startProcessAtPort` runs a shell and polls `SSHUtil.isPortUsed` through `IdempotentConfirmer`; `showInstanceRecentLog` runs `tail -n` on the log dir.
- **Directories**: `getMachineRelativeDir`/`isK8sMachine` read `machine_info.k8s_type` to choose between `MachineProtocol.getDir` and `getK8sDir`; `getInstanceRemoteBasePath` builds `<REDIS|PIKA_INSTALL_BASE_DIR>/<app name>/<type>-<port>` from `app_desc`.
- **Aggregates**: `getMachineStats*`, `getAllMachineStats`, `getMachineMemoryDetail`, `getMaxMemoryDistribute`, `getUsedMemoryDistribute`, `getmachineStatsVoList`, `getMachineInfoAndUsedInfo` combine `machine_info`, `machine_statistics`, `instance_info`, `instance_statistics` and `resource` (installed Redis versions) in Java or via `MachineDao.getMachineInfoAndUsedInfo`.
- **Environment checks**: `getAllMachineEnv`/`getExceptionMachineEnv` SSH into every machine (`container_cmd`) and every distinct `real_ip` (`machine_cmd`) in parallel on the `ForkJoinPool` bean (30 s per phase) and classify results with `MachineEnv.checkContainer/checkHost` and `CheckEnum`.

`MachineDeployCenterImpl`: `addMachine` upserts `machine_info`; `removeMachine` sets `machine_info.available = 0` and deletes the host's `machine_statistics` and `server` rows; rooms go through the annotation-based `MachineRoomDao` (`machine_room`); `updateMachineRelation`/`getMachineRelationList`/`checkMachineSyncStatus` use `machine_relation`.

## Dependencies
- Uses: `com.sohu.cache.dao` (`MachineDao`, `MachineStatsDao`, `MachineRoomDao`, `MachineRelationDao`, `ServerStatusDao`, `InstanceDao`, `InstanceStatsDao`, `AppDao`, `ResourceDao`), `com.sohu.cache.ssh` (static `SSHUtil` for most calls, injected `SSHService` only in `getAllMachineEnv`), `com.sohu.cache.async`, `com.sohu.cache.machine.PortGenerator`, `com.sohu.cache.protocol.MachineProtocol`, `com.sohu.cache.redis.RedisCenter`, `com.sohu.cache.stats.instance.InstanceStatsCenter`, `com.sohu.cache.report.ReportDataComponent`, `com.sohu.cache.alert.EmailComponent`, `com.sohu.cache.web.service.AppAlertRecordService`, `com.sohu.cache.web.vo.MachineEnv`/`MachineStatsVo`, `com.sohu.cache.web.enums`.
- Used by: everything that injects `MachineCenter`/`MachineDeployCenter`, see `com.sohu.cache.machine`. `BrevitySchedulerImpl` / `BrevitySchedulerImpl_Original` are the only callers of `asyncCollectMachineInfo`/`asyncMonitorMachineStats`.

## Notes
- Tables: `machine_info`, `machine_statistics`, `machine_room`, `machine_relation`, `server`, plus reads of `instance_info`, `instance_statistics`, `app_desc`, `resource` and writes to `standard_statistics`/`instance_minute_stats` (via `InstanceStatsCenter`). Server/nmon stats (`server`, `server_stat`) are a separate concern owned by `com.sohu.cache.server`; this package only deletes the `server` row on machine removal.
- `// todo 合并SSHUTIL 到 SSHService` (line 140): collection, port checks and `scp` still use the static `SSHUtil` with `ConstUtils.USERNAME/PASSWORD`; only the environment checks use the pooled `SSHService`.
- The directory constants in `MachineProtocol` are `static final` strings built from `ConstUtils.CACHECLOUD_BASE_DIR` at class-initialisation time, so a later change of `cachecloud.base.dir` does not move them.
- `collectMachineInfo` dereferences `machineInfo.getMem()` without a null check (NPE if the IP is missing from `machine_info`); `checkMachineMemory` dereferences `machineStats` before its null check.
- `getMachineStats(ipLike, ...)`, `getAllValidMachineMem`, `getAllMachineEnv` use `parallelStream()`/`ForkJoinPool`, issuing one DAO query or one SSH session per machine.
- `MachineDeployCenterImpl.addMachine` javadoc says it also enables stats/monitoring ("并统计、监控"); it only saves the row.
