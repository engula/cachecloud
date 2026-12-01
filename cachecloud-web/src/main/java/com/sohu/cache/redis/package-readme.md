# `com.sohu.cache.redis`

Module: `cachecloud-web` · Core Redis subsystem: facade interfaces for operating managed Redis instances (standalone/sentinel/cluster), deploying and configuring them, and the app's own "assist" Redis.

## Purpose
This package holds the service *interfaces* (plus two small helper classes) of the Redis subsystem; the implementations live in `com.sohu.cache.redis.impl`. Anything that needs to talk to a managed Redis instance, deploy/reshard/failover one, or render a `redis.conf` goes through `RedisCenter`, `RedisDeployCenter` or `RedisConfigTemplateService`. `AssistRedisService` is unrelated to managed instances: it is the web app's *own* Redis client (task-flow logs, diagnostic results, scheduler state).

Three distinct concerns share this package:
- **Managed instances (runtime data plane)** — `RedisCenter`: open Jedis connections, run `INFO`/`CLUSTER` commands, collect stats/slowlog/latency, scan keys, execute console commands, topology helpers.
- **Deployment / configuration (control plane)** — `RedisDeployCenter` (start/failover/add nodes via SSH), `RedisConfigTemplateService` (render config files from DB templates), `RedisClusterNode` + `RedisClusterReshard` (cluster slot migration).
- **App's own Redis** — `AssistRedisService` (thin string/Protostuff wrapper over one `JedisPool`).

## Key classes
| Class | Role |
|---|---|
| `RedisCenter` | Facade for every operation on managed instances: `getJedis`/`getAdminJedis`/`getJedisSentinelPool`, `collectRedisInfo`/`collectRedisSlowLog`/`collectRedisLatencyInfo`, `isRun`/`isMaster`/`hasSlaves`, `executeCommand`/`executeAdminCommand`, big-key/idle-key scans, `getClusterSlotsMap`/`getClusterLossSlots`, failover status probes, `configGet`/`configSetAndRewrite`. |
| `RedisDeployCenter` | Deployment and topology changes: `deployClusterInstance`/`deploySentinelInstance`/`deployStandaloneInstance`, `modifyAppConfig`/`modifyInstanceConfig`, `addSlave`/`addSentinel`/`addSlotsFailMaster`, `sentinelFailover`/`clusterFailover`, `delNode`, `fixPassword`, `slaveOf`, `addInstanceToUnhealthyApp`. |
| `RedisConfigTemplateService` | CRUD on per-version config templates (`InstanceConfig`) and rendering of redis/sentinel config lines (`handleCommonConfig`, `handleSentinelConfig`, `handleClusterConfig`, `handleRedisConfig`); also Redis binary/tool installation and slave version-upgrade helpers (`slaveUpdateConfig`, `slaveFailover`, `slaveIsPsync`). |
| `AssistRedisService` | Generic string/list/set/zset/hash operations against CacheCloud's own Redis; `set`/`get` serialize with Protostuff, `*WithNoSerialize` variants use plain strings. |
| `RedisClusterNode` | POJO holding a master host and optional slave host for cluster deployment. |
| `RedisClusterReshard` | Not a Spring bean. Imperative slot migration: `joinCluster` (meet + replicate) and `migrateSlot` (IMPORTING/MIGRATING, `MIGRATE` keys in batches of `migrateBatch` = 10, `SETSLOT … NODE` on every master), persisting progress to `instance_reshard_process`. |

Sub-packages: `com.sohu.cache.redis.impl` (implementations), `com.sohu.cache.redis.enums` (config/INFO/alert/command-whitelist enums), `com.sohu.cache.redis.util` (Jedis helpers, auth, Protostuff serializer).

## How it's wired
The interfaces here are not beans. Their implementations in `com.sohu.cache.redis.impl` are annotation-scanned: `@Service("redisCenter")`, `@Service("redisDeployCenter")`, `@Service("redisConfigTemplateService")`, `@Component` (`AssistRedisServiceImpl`). `RedisClusterNode`/`RedisClusterReshard` are plain objects created by `com.sohu.cache.stats.app.impl.AppDeployCenterImpl`.

## Dependencies
- Uses: `com.sohu.cache.dao` / `com.sohu.cache.entity` (app, instance, stats, slow-log, latency, reshard, config-template tables); `com.sohu.cache.machine` and `com.sohu.cache.ssh` (remote shell for redis-cli execution, config file creation, process start); `com.sohu.cache.async` (slow-log thread pool); `com.sohu.cache.stats.instance` (`InstanceStatsCenter` for per-minute INFO diffs); `com.sohu.cache.report.ReportDataComponent` (pluggable hooks for collected data); Jedis 3.7.0.
- Used by: `com.sohu.cache.web.controller`, `com.sohu.cache.web.service.impl`, `com.sohu.cache.task.tasks`, `com.sohu.cache.schedule`, `com.sohu.cache.stats.app`, `com.sohu.cache.stats.instance`, `com.sohu.cache.log` (`TaskFlowRecordAppender` writes task-flow logs via `AssistRedisService`).

## Notes
- **Two unrelated connection models.** Managed instances are reached with a *fresh `Jedis` per call* (`getJedis`/`getAdminJedis`; the caller must `close()`); only `getMaster`/`getSlave0` reuse a per `host:port` `JedisPool` cache. The app's own Redis is one `JedisPool` built from `cachecloud.redis.main.host/port/password` (see `com.sohu.cache.redis.impl`). Nothing in the managed-instance path uses Spring Data Redis.
- Console commands are **not** executed through Jedis: `executeCommand` builds a `redis-cli` shell (`RedisProtocol.getExecuteCommandShell`) and runs it over SSH via `MachineCenter.executeShell`; non-test apps are restricted to `RedisReadOnlyCommandEnum` (see `com.sohu.cache.redis.enums`). `executeAdminCommand` (Jedis `sendCommand`, or `redis-cli` over SSH for the `(appId, host, port, command, timeout)` overload) and `executeAdminRedisCommandByJedis` bypass the whitelist.
- `getJedisSentinelPool` returns a brand-new `JedisSentinelPool` on every call (master name taken from the sentinel `InstanceInfo.cmd`); `executeCommand` destroys it after use.
- `RedisClusterReshard` reads the app password from `AppDesc.passwordMd5` and parses the Redis version from `SystemResource.name` (`<name>-<major>.<minor>.<patch>`) to decide whether `MIGRATE` must send `AUTH` (Redis < 4.0.7 → no auth). Retries use `com.sohu.cache.util.IdempotentConfirmer`.
