# `com.sohu.cache.machine`

Module: `cachecloud-web` · Host (machine) abstractions: stats collection, port allocation, config push, machine/room lifecycle.

## Purpose
The `MachineCenter`/`MachineDeployCenter` interfaces the rest of the application uses to talk about hosts, VMs, containers and k8s pods (rows of `machine_info`), plus `PortGenerator`, the static helper that picks free Redis/Sentinel ports on a host by inspecting its process list over SSH. Touch it when adding a machine-level capability or changing how ports are chosen. Implementations live in `com.sohu.cache.machine.impl`.

## Key classes
| Class | Role |
|---|---|
| `MachineCenter` | Interface: collect and monitor host stats (sync and async), start a process at a port and verify it, run shell commands, allocate a free port, push a config file, list machines with memory/instance aggregates, per-host instance lists and recent logs, Redis instance base paths, k8s-aware directories, environment and memory checks. |
| `MachineDeployCenter` | Interface: add/remove a machine and a machine room, and record/query pod (virtual IP <-> host) relations for k8s sync tasks. |
| `PortGenerator` | `static synchronized getRedisPort(ip)` / `getRedisSentinelPort(ip)`: run `ps -ef \| grep redis-server` (or `redis-sentinel`) over SSH, take max port + 1, skip ports reported in use by `SSHUtil.isPortUsed`, and keep a per-IP Guava `AtomicLongMap` high-water mark so back-to-back calls don't collide before the process is up. Redis starts at 6379, Sentinel at `ConstUtils.REDIS_SENTINEL_BASE_PORT` (26379). |
| `MachineProperty` | `Comparator<MachineProperty>` ordering by traffic, then load, then memory (javadoc: "traffic > load > memory"); not referenced anywhere. |

Sub-package: `com.sohu.cache.machine.impl` (`MachineCenterImpl`, `MachineDeployCenterImpl`).

## How it's wired
`PortGenerator` is a static utility. The interfaces are bound by their implementors' `@Service("machineCenter")` / `@Service("machineDeployCenter")` annotations; no XML. `MachineCenter` is injected into `BaseController` and the controllers `AppController`, `AppManageController`, `AppDataMigrateController`, `RedisVersionUpgradeController`, `TotalManageController`, `BaseTask`, `RedisCenterImpl`, `RedisDeployCenterImpl`, `RedisConfigTemplateServiceImpl`, the centers under `com.sohu.cache.stats`, `BrevitySchedulerImpl`/`BrevitySchedulerImpl_Original`, `AppServiceImpl` and `MigrateServiceImpl`. `MachineDeployCenter` is injected into `MachineManageController`, `OperationController` and `InstanceDeployCenterImpl`.

## Dependencies
- Uses: `com.sohu.cache.ssh` (`SSHUtil` static API, `SSHException`), `com.sohu.cache.constant` (`MachineInfoEnum`, `InstanceStatusEnum`, symbol/empty constants), `com.sohu.cache.util.ConstUtils`, `com.sohu.cache.entity` (`MachineInfo`, `MachineStats`, `MachineRoom`, `MachineRelation`, `InstanceInfo`, `InstanceStats`, ...), `com.sohu.cache.web.enums`, `com.sohu.cache.web.vo`.
- Used by: `com.sohu.cache.redis.impl` (port allocation, config push, shell), `com.sohu.cache.task` (install/deploy tasks call `createRemoteFile`, `startProcessAtPort`, `executeShell`), `com.sohu.cache.stats.app.impl` and `com.sohu.cache.stats.instance.impl` (deploy, reshard, migration), `com.sohu.cache.schedule.brevity.impl` (minute-level collection trigger), `com.sohu.cache.web.controller` and `com.sohu.cache.web.service.impl`.

## Notes
- `PortGenerator.getMaxPortStrOld` is `@Deprecated`; its replacement parses the process list in Java instead of `awk`.
- `PortGenerator` SSH calls use the global `ConstUtils.USERNAME`/`PASSWORD` (from `system_config`), not per-machine credentials stored in `machine_info`.
- `MachineProperty` is dead code; nothing sorts with it.
- Port allocation state is per-JVM only: `PortGenerator` keeps `static synchronized` in-memory counters, so the `instance_info` check in `MachineCenterImpl.getAvailablePort` is the only cross-process safeguard.
