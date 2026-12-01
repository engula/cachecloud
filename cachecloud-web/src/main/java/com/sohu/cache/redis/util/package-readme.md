# `com.sohu.cache.redis.util`

Module: `cachecloud-web` · Low-level Jedis helpers: CacheCloud password auth, raw command/keyword enums, latency reply parsers, `CLUSTER NODES` parsing and Protostuff serialization.

## Purpose
Static helpers and small data holders that fill gaps in Jedis 3.7.0 or centralise tricks used by `com.sohu.cache.redis.impl`. Nothing here is a Spring bean.

## Key classes
| Class | Role |
|---|---|
| `AuthUtil` | `auth(Jedis, password)` implementing CacheCloud's two password layouts (see Notes); `getAppIdMD5(appId)`. |
| `Command` | `enum ProtocolCommand` with the full Redis command list (incl. `ACL`, `MEMORY`, `LATENCY`, streams, `CLUSTER`) plus nested `SearchCommand` (`FT.*`) and `JSONCommand` (`JSON.OBJLEN`, `JSON.GET`) for commands Jedis 3.7 does not expose. |
| `Keyword` | `enum` of sub-command keywords (`LATEST`, `HISTORY`, `RESET`, `IDLETIME`, `USAGE`, …) with pre-encoded lowercase `raw` bytes; used only by `JedisUtil`/`PipelineUtil`. |
| `JedisUtil` | `latencyLatest(Jedis)` (`LATENCY LATEST` → `List<LatencyItem>`), `sentinelFlushConfig`, `getHostPort`. |
| `PipelineUtil` | Pipelined `sendCommand` wrappers: `latencyHistory`, `latencyReset`, `clusterCountKeysInSlot`, `debug`, `objectIdletime`, `memoryUsage`. |
| `LatencyItem` / `LatencyHistoryItem` | Parse one `LATENCY LATEST` / `LATENCY HISTORY` nested multi-bulk entry (`event,timestamp,latest,max` / `timestamp,executionTime`). |
| `ClusterNodeInformationParser` / `ClusterNodeInformation` | Parse one line of `CLUSTER NODES` into node address + available/importing/migrating slot lists (slot columns start at index 8; `[`-prefixed ranges are in transition). |
| `ProtostuffSerializer` / `VO` | Protostuff runtime-schema serializer that wraps any object in `VO<T>` (schema cached per class in a `ConcurrentHashMap`); used by `AssistRedisServiceImpl.set/get`. |

## How it's wired
Not wired; static utility classes and POJOs.

## Dependencies
- Uses: Jedis 3.7.0 (`Jedis`, `Client`, `Pipeline`, `ProtocolCommand`, `SafeEncoder`, `DebugParams`), `com.dyuproject.protostuff`.
- Used by: `com.sohu.cache.redis.impl` (all of them), `com.sohu.cache.task.tasks.diagnosticTask` (`InstanceBigKeyTask`, `InstanceIdleKeyTask`, `InstanceSlotAnalysisTask` → `PipelineUtil`), `com.sohu.cache.task.tasks.install.RedisServerInstallTask` (`AuthUtil`), `com.sohu.cache.task.tasks.RedisClusterAppDeployTask` (`JedisUtil`), `com.sohu.cache.web.controller.AppManageController` and `com.sohu.cache.entity.AppDesc` (`AuthUtil`), `com.sohu.cache.util.DemoCodeUtil` (`ProtostuffSerializer`).

## Notes
- `AuthUtil.auth`: a password containing `:cc:` (`SPLIT_KEY`) is treated as `appId:cc:md5` — it first tries the supplied md5, then recomputes `MD5(SECRET_KEY + ":" + appId)` and tries that; anything without `:cc:` is sent verbatim with `AUTH`. `SECRET_KEY` is a hard-coded constant in the source (commented as the client-side secret, changeable). On success with a broken connection the `Jedis` is closed; on failure a `JedisConnectionException("invalid password")` is thrown. A blank password is treated as "pass".
- `Command` is imported but never used by `com.sohu.cache.web.controller.AppController`.
