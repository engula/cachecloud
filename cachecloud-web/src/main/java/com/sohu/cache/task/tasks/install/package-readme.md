# `com.sohu.cache.task.tasks.install`

Module: `cachecloud-web` · Per-instance installation tasks for a Redis server (standalone, replica or cluster node) and a Redis sentinel.

## Purpose
The leaf tasks that put a config file and a running process on one host. They are created by the app-deploy tasks in `com.sohu.cache.task.tasks` (`RedisStandaloneAppDeployTask`, `RedisClusterAppDeployTask`, `RedisSentinelAppDeployTask`, `TwemproxyAppDeployTask`) through `TaskService.addRedisServerInstallTask` / `addRedisSentinelInstallTask` with `parentTaskId` set, and are waited on with `TaskConstants.REDIS_SERVER_INSTALL_TIMEOUT` / `REDIS_SENTINEL_INSTALL_TIMEOUT` (600 s each). Touch this package to change how an instance is configured or started. There is no install task for pika, codis, nutcracker or redis-port; `BaseTask` still carries their service-template code paths.

## Key classes
| Class | Role |
|---|---|
| `RedisServerInstallTask` | Steps `init` → `checkIsExist` → `prepareRelateDir` → `prepareRelateBin` → `pushConfig` → `pushService` → `startServer` → `checkIsRun`. Params `appId`, `host`, `port`, `maxMemory` (> 0), `is_cluster`; the Redis build comes from the app's `versionId` (`resourceService.getResourceById(appService.getByAppId(appId).getVersionId())`), the `db_version` param is unused. `checkIsExist` aborts if something already answers on `host:port`. `pushConfig` calls `redisConfigTemplateService.checkAndInstallRedisResource`, renders the config with `redisConfigTemplateService.handleRedisConfig(...)` adding `requirepass`/`masterauth` (the app password: `AuthUtil.getAppIdMD5(appId)` unless a custom password is set) and writes it remotely as `RedisProtocol.getConfig(port, isCluster)` via `machineCenter.createRemoteFile`. `startServer` runs `redisDeployCenter.getRedisRunShell(isCluster, host, port, redisDir)` through `machineCenter.startProcessAtPort`; `checkIsRun` sleeps 3 s and verifies with `redisCenter.isRun(host, port, password)`. |
| `RedisSentinelInstallTask` | Steps `init` → `checkIsExist` → `prepareRelateDir` → `prepareRelateBin` → `pushService` → `pushConfig` → `startServer` → `checkIsRun`. Params `appId`, `host`, `port`, `quorum` (validated > 0 but not passed to the config builder), `masterRedisServerNodes` (must contain exactly one master, whose `masterName` is used for `sentinel monitor` and a `sentinel auth-pass <masterName> <appPassword>` line). Config built by `redisConfigTemplateService.handleSentinelConfig`, written as `RedisProtocol.getConfig(port, false)`; started with `redisDeployCenter.getSentinelRunShell`. |

## How it's wired
`@Component("<SimpleName>") @Scope("prototype")`; the bean names are exposed as `TaskConstants.REDIS_SERVER_INSTANCE_INSTALL_CLASS` and `REDIS_SENTINEL_INSTANCE_INSTALL_CLASS`. The `instance_info` rows are inserted earlier by the parent (`BaseTask.saveInstance`, status `NEW_STATUS`) and flipped to `GOOD_STATUS` by the parent after all installs succeed; the install tasks themselves do not touch `instance_info`.

## Dependencies
- Uses: `com.sohu.cache.task`, `com.sohu.cache.task.constant` (`TaskConstants`, `InstanceTypeEnum`), `com.sohu.cache.redis` (`RedisConfigTemplateService`, `RedisDeployCenter`, `RedisCenter`), `com.sohu.cache.redis.enums.RedisConfigEnum`, `com.sohu.cache.redis.util.AuthUtil`, `com.sohu.cache.machine.MachineCenter`, `com.sohu.cache.web.service` (`AppService`, `ResourceService`), `com.sohu.cache.protocol.RedisProtocol`, `com.sohu.cache.entity.SystemResource`, `com.sohu.cache.util.ConstUtils`, `com.sohu.cache.constant.AppDescEnum.MaxmemoryPolicyType`.
- Used by: `com.sohu.cache.task.tasks.RedisStandaloneAppDeployTask`, `RedisClusterAppDeployTask`, `RedisSentinelAppDeployTask`, `TwemproxyAppDeployTask` (through `TaskServiceImpl`).

## Notes
- `prepareRelateDir`, `prepareRelateBin` and `pushService` are placeholders in the current code: the `BaseTask` versions return `SUCCESS` immediately (`//todo`), `prepareRelateBin` only checks that the app exists, and both `pushService` overrides return `SUCCESS` with the real call commented out. Directories, binaries and the start command are instead handled inside `pushConfig`/`startServer` (`checkAndInstallRedisResource` is called in both).
- `redisDir` falls back to `ConstUtils.REDIS_DEFAULT_DIR` when the app has no version resource. `instanceRemoteBasePath` (= `ConstUtils.CACHECLOUD_BASE_DIR`, `cachecloud.base.dir`, default `/opt`) is computed only for log messages; the remote file path is decided by `machineCenter.createRemoteFile(host, RedisProtocol.getConfig(...), lines)`.
