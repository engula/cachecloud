# `com.sohu.cache.client.command`

Module: `cachecloud-web` · Hystrix command that builds the per-app topology response served to SDK clients.

## Purpose
`AppClientCommand` is the unit of work behind `GET /cache/client/redis/{type}/{appId}.json`: it validates the app, assembles cluster/sentinel/standalone connection details from the DB, records the calling client's version and keeps a per-app in-memory cache that doubles as the Hystrix fallback. `AppClientParams` is its per-request parameter object with a per-call cache.

## Key classes
| Class | Role |
|---|---|
| `AppClientCommand` | `HystrixCommand<Map<String,Object>>`; `run()` → `checkRedisApp` → `getRedisClusterInfo`/`getRedisSentinelInfo`/`getRedisStandaloneInfo` → `addAppClient` (cache). `getFallback()` returns the cached map for the appId. The public `getRedis*Info(boolean clientRequest)` methods are also called directly (outside Hystrix) by `AppClientServiceImpl.initApps()` at startup. |
| `AppClientParams` | Holds `appId`, requested `type`, `appClientIp`, `clientVersion` plus mutable per-call caches `cacheAppDesc`, `cacheInstanceInfos`, `cacheMaxVersion` (populated at startup warm-up so a request can skip DB lookups). |

## How it's wired
Not a bean. `AppClientServiceImpl` (`<bean id="appClientService">` in `spring/spring-client-report.xml`) constructs a new `AppClientCommand` per request, passing `AppDao`, `InstanceDao`, `ClientVersionService` and its own `ConcurrentMap<Long, Map<String,Object>> appClientMap`.

## Dependencies
- Uses: `com.sohu.cache.dao.AppDao`, `com.sohu.cache.dao.InstanceDao`, `com.sohu.cache.client.service.ClientVersionService`, `com.sohu.cache.entity.AppDesc`/`InstanceInfo`, `com.sohu.cache.constant.ClientStatusEnum`, `com.sohu.cache.util.ObjectConvert` (`assembleInstance` → space-separated `host:port` list), `com.sohu.cache.util.ConstUtils`, Hystrix.
- Used by: `com.sohu.cache.client.service.impl.AppClientServiceImpl` (constructs the command), `com.sohu.cache.client.heartbeat.RedisClientController` (builds `AppClientParams`).

## Notes
- Hystrix settings: commandKey `cacheClient`, groupKey `appClientService`, threadPoolKey `appClientPool`, execution timeout 4000 ms (`DEFAULT_TIMEOUT`), thread pool core 30 (`DEFAULT_POOL_SIZE`), fallback isolation semaphore 100.
- Response keys: `status` (`ClientStatusEnum.GOOD/ERROR`), `message` on error, `appId`, `type`; cluster → `shardNum`, `shardInfo`; sentinel → `sentinels` (space-separated), `masterName` (from the sentinel `InstanceInfo.cmd`); standalone → `standalone` (`ip:port` of the last online instance). `pkey` is added when the version check passes.
- Version resolution in `beforeProcess`: request `clientVersion` → cached max version for the app → `clientVersionService.getAppMaxClientVersion(appId)` → literal `"1.7-SNAPSHOT"`. `addPkey` takes `clientVersion.substring(0, 3)` as a double (a shorter version string would throw) and includes `pkey` when ≥ 1.7.
- `getFallback` can return `null`: if the app was never successfully cached, `appClientMap.get(appId)` is `null` and only an error line is logged.
- `checkRedisApp` accepts `type == null` only for cluster apps (then taken from `AppDesc`), but `RedisClientController` always passes a concrete type.
- Startup warm-up (`initApps`) calls the `getRedis*Info(false)` path directly, i.e. not through Hystrix, and with `clientRequest = false` so no client-version row is written.
