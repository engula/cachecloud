# `com.sohu.cache.web.vo`

Module: `cachecloud-web` · Value objects: app read model, redis check/restart DTOs, machine environment, JSON response wrappers.

## Purpose
Data carriers with no behaviour beyond Lombok accessors and a few derived fields. They fall into four groups: the application read model `AppDetailVO` (aggregated by `AppStatsCenter`, consumed by inspectors, alert recording and controllers), the redis config/command check DTOs used by `AppRedisConfigCheckService`/`AppRedisCommandCheckService`, the rolling-restart DTOs used by `AppScrollRestartService`, and small generic types (`MachineEnv`, `MachineStatsVo`, `RedisInfo`, `RedisSlowLog`, `AlertConfig`, `ExecuteResult`, `GeneralResponse`). Touch this package when a controller/service payload gains a field.

## Key classes
### Read models
| Class | Role |
|---|---|
| `AppDetailVO` | Per-app aggregate: `appDesc`, `mem`/`currentMem`, `machineNum`/`masterNum`/`slaveNum`/`sentinelNum`, `currentObjNum`, `conn`, `memUseThreshold`/`hitPercentThreshold`, `memUsePercent`, `highestMemFragRatio` (+ `instIdWithHighestMemFragRatio`), `hitPercent`, `currentDisk`/`diskUsePercent`, `appUsers`, `alertUsers`; derived `getPhoneList()` (from `appUsers`), `getWeChatList()`/`getEmailList()` (from `alertUsers`). Built by `AppStatsCenterImpl.getAppDetail`. |
| `AppUserVo` | `AppUser` + `bizName`/`bizDesc`; `resultType` of `AppUserDao.getUserWithBizList`. |
| `MachineStatsVo` | Per-machine-room totals (machine mem/disk, instance max/used mem, applied/used disk) with guarded ratio getters (`getMachineMemUsedRatio`, `getInstanceMemUsedRatio`, `getInstanceDiskUsedRatio` return 0 on an empty denominator). Returned by `MachineCenter.getmachineStatsVoList`. |
| `RedisSlowLog` | Slow-log entry: `id`, `timeStamp`, `executionTime` (microseconds), `command`, `date` (defensively copied). |
| `RedisInfo` | Node of a master→slave tree (`ip`, `port`, `version`, `role`, nested `redisInfoList`) with display helpers `getInfo`/`getRedisInfo`/`getIpAndPortInfo`; used by `AppMigrateController`. |

### Redis config / command checks (both via `InstanceOperationController`)
| Class | Role |
|---|---|
| `AppRedisConfigCheckVo` | Request: `appId`, `versionId`, `configName`, `compareType`, `expectValue`. |
| `RedisConfigCheckResult` | Per-run summary: `key` (uuid), `createTime`, `versionId`, `configName`, `compareType`, `expectValue`, `userName`, `success`; stored as JSON in the assist Redis list `redis:check:result` / string `redis:check:result:<uuid>`. |
| `AppRedisConfigCheckResult` | Per-app detail: `appDesc`, `appId`, `configName`, `compareType`, `expectValue`, `instanceCheckList`, `success`, `instanceIds` (comma-joined ids of failing instances). |
| `InstanceRedisConfigCheckResult` | Per-instance: `success`, `configName`, `expectValue`, `realValue`, `instanceInfo`. |
| `AppRedisCommandCheckVo` | Request: `machineIps`, `podIp`, `command`, `checkType`, `infoIndicate`, `indicateName`, `maxTry` (default 40), `expectValue`, `minuteInternal` (default 10). |
| `RedisCommandCheckResult` | Per-run summary (`key` uuid, `machineIps`, `podIp`, `command`, `userName`, `success`); stored under `redis:command:check:result` / `…:<uuid>`. |
| `AppRedisCommandCheckResult` | Per-run detail with `instanceCheckList`. |
| `InstanceRedisCommandCheckResult` | Per-instance: `success`, `message`, `instanceInfo`. |

### Rolling restart / config change
| Class | Role |
|---|---|
| `AppRedisConfigVo` | Request: `appId`, `recordId`, `configFlag`, `transferFlag`, `instanceList`, `configList`, `quickFinishFlag` (skip the inter-group sleep); `getInstanceList()` returns an empty list for null input and drops id `0`. |
| `RedisConfigVo` | One `configName`/`configValue` pair. |
| `MasterSlaveGroupBo` | `master`, `slaveList`, `MasterSlaveExistEnum masterSlaveExistEnum`; internal to `AppScrollRestartServiceImpl`. |
| `ExecuteResult` | `success` + `message` with `ok()`/`ok(message)`/`error()`/`error(message)`; returned by `AppScrollRestartService.handleRestart`. |
| `RedisClusterNode` | Parsed `CLUSTER NODES` entry: `hostPort`, `role`, `fail`, `connected`, `slots`, `masterHostPort`; used by `MigrateServiceImpl`, `RedisDeployCenterImpl` and `AppDeployCenterImpl`. |

### Machine environment and misc
| Class | Role |
|---|---|
| `MachineEnv` | Container parameters (`overcommit_memory`, `swappines`, THP enable/defrag, `nproc`) and host parameters (`somaxconn`, `fsync_delay_times`, `nproc_threads`, `sshPass`, `unlimit_used`/`unlimit`, `diskUsed`, `instanceNum`); static `checkContainer(env)`/`checkHost(env)` compare them with hard-coded expected values and return a `CheckEnum` value; `getDefaultEnv()` is the all-`-1` placeholder shown when collection failed. |
| `AlertConfig` | `value`/`info` pair with explicit `equals`/`hashCode`; used by `InstanceAlertValueController.distinctUsedGlobalAlert`. |
| `GeneralResponse<T>` | JSON envelope `success`/`status`/`error`/`data` with `ok()`/`ok(data)`/`error(status, error)`; used by `LoginController.loginCheck`, `AppScrollRestartController`, and `CloudVmManageController`. Sub-package `cloud/` holds all `cloud-provider-adaptor` request/VO models (see `cloud/package-readme.md`). |

## How it's wired
Plain POJOs: Lombok `@Data` everywhere except `AlertConfig` (hand-written accessors). Not Spring beans and not MyBatis alias types; the only one referenced from a mapper is `AppUserVo`, spelled out fully-qualified as the `resultType` of `AppUserDao.getUserWithBizList` (it lies outside `typeAliasesPackage`). `GeneralResponse` is serialised with fastjson `JSONObject.toJSONString` in `AppScrollRestartController` and via `@ResponseBody` in `LoginController.loginCheck`; the check-result objects are serialised with fastjson into the assist Redis.

## Dependencies
- Uses: `com.sohu.cache.entity` (`AppDesc`, `AppUser`, `InstanceInfo`), `com.sohu.cache.web.enums` (`CheckEnum`, `MasterSlaveExistEnum`), `com.sohu.cache.web.util.DateUtil`, `org.apache.commons.collections`, lombok.
- Used by: `com.sohu.cache.web.controller` (`InstanceOperationController`, `AppScrollRestartController`, `AppMigrateController`, `AppStatController`, `TotalManageController`, `AppController`, `UserManageController`, `LoginController`, `InstanceAlertValueController`, `InstanceController`); `com.sohu.cache.web.service` and `.impl`; `com.sohu.cache.web.util.AppEmailUtil`; `com.sohu.cache.stats.app` (`AppStatsCenterImpl`, `AppDailyDataCenterImpl`), `com.sohu.cache.stats.instance.impl.InstanceDeployCenterImpl`; `com.sohu.cache.inspect.impl`; `com.sohu.cache.machine.MachineCenterImpl`; `com.sohu.cache.redis.impl`; `com.sohu.cache.dao.AppUserDao`; `com.sohu.cache.entity.AppDailyData` (holds an `AppDetailVO`).

## Notes
- `AppDetailVO.java` and `AppUserVo.java` have CR (`\r`) line terminators, so `wc -l` reports 0 and some tools show them as empty; they are not.
- Several Javadoc headers are copy-pasted and misleading: `AppRedisCommandCheckVo` is documented as "应用redis 配置校验" (config check) but is the command-check request; in `RedisCommandCheckResult`/`AppRedisCommandCheckResult` the fields commented "配置项" hold a uuid (`key`) and a command name (`command`); in `AppRedisConfigCheckResult` the field documented as "应用id" is `appDesc`.
- `MachineEnv`: `swappines` is a misspelling of `swappiness`; `checkHost` ignores `sshPass`, `unlimit` and `instanceNum`; `checkContainer` requires exact string equality for `overcommit_memory`, `swappines` and `nproc`.
- `ExecuteResult.ok(String)` and `GeneralResponse.ok()`/`ok(T)`/`error(...)` return raw types (unchecked at the call sites).
- `AppRedisCommandCheckResult.success` is set to `false` before the instance loop and never set back to `true`, so the stored detail always reports `success=false` even when the run succeeded (the per-run `RedisCommandCheckResult.success` is the one that reflects the outcome).
