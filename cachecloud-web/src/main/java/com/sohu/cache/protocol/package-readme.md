# `com.sohu.cache.protocol`

Module: `cachecloud-web` · Constants and string builders for the on-host directory layout and Redis start commands.

## Purpose
Despite the name this is not a wire protocol: it is the home of the directory layout CacheCloud expects on Redis hosts (`{CACHECLOUD_BASE_DIR}/cachecloud/{conf,data,logs}`, with per-host k8s variants) and of the exact shell command lines used to start `redis-server`/`redis-sentinel`, invoke `redis-cli` and run nutcracker (Twemproxy). Touch it when the on-host layout, config-file naming or start commands change; the strings built here are sent to hosts over SSH by the deploy and task code.

## Key classes
| Class | Role |
|---|---|
| `MachineProtocol` | Directory constants `CONF_DIR`, `DATA_DIR`, `LOG_DIR` (under `ConstUtils.CACHECLOUD_BASE_DIR`, default `/opt`), `K8S_CONF_DIR`/`K8S_DATA_DIR`/`K8S_LOG_DIR` (same, with a `%s` host segment), `TMP_DIR=/tmp/cachecloud/`, `ENCODING_UTF8`. Helpers: `getConfPath(instanceBasePath)`, `getDir(dirType)`, `getK8sConfDir/DataDir/LogDir(host)`, `getK8sDir(host, dirType)` (`dirType` is `DirEnum` from `com.sohu.cache.redis.enums`). |
| `RedisProtocol` | Command and config-name builders: `getRunShellByVersion`, `getSentinelShellByVersion`, `getK8sRunShellByVersion`, `getK8sSentinelShellByVersion` (start commands redirecting output to the log dir), `getConfig(port, isCluster)`, `getExecuteCommandShell` (`redis-cli ... --raw`), `getExecuteAdminCommandShell`, `getRedisPortPidFilePath`, and nutcracker file-name/launcher helpers. |

## How it's wired
Static utility classes; no Spring beans.

## Dependencies
- Uses: `com.sohu.cache.util.ConstUtils` (`CACHECLOUD_BASE_DIR`), `com.sohu.cache.redis.enums.DirEnum`, `com.sohu.cache.web.util.DateUtil`.
- Used by: `com.sohu.cache.redis.impl` (`RedisCenterImpl`, `RedisDeployCenterImpl`, `RedisConfigTemplateServiceImpl`), `com.sohu.cache.machine.impl.MachineCenterImpl`, `com.sohu.cache.task.BaseTask` and `com.sohu.cache.task.tasks.install` (`RedisServerInstallTask`, `RedisSentinelInstallTask`), `com.sohu.cache.stats.app.impl` (`RedisMigrateToolCenterImpl`, `RedisShakeCenterImpl`), `com.sohu.cache.web.service.impl` (`ResourceServiceImpl`, `AppRedisCommandCheckServiceImpl`, `AppScrollRestartServiceImpl`), `com.sohu.cache.redis.enums.RedisConfigEnum` (only `DATA_DIR`, as the default for the `dir` config).

## Notes
- `MachineProtocol`'s directory constants are `static final` and read `ConstUtils.CACHECLOUD_BASE_DIR` once at class load; `ConfigServiceImpl` (`@PostConstruct`) later assigns that field from the config table (`cachecloud.base.dir`), which already-initialised constants do not follow.
- Config file names: `redis-cluster-{port}.conf` for cluster instances, `redis-sentinel-{port}.conf` for every non-cluster instance (the constant is called `COMMON_CONFIG`).
- Of the nutcracker helpers only `getNutCrackerConfName()` has a caller (`RedisCenterImpl`); the start/run command builders are unreferenced.
