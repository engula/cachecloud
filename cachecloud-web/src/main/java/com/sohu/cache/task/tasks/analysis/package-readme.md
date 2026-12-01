# `com.sohu.cache.task.tasks.analysis`

Module: `cachecloud-web` · Per-instance key analyses (type, big key, TTL, idle time, value size) run as child tasks of `AppKeyAnalysisTask`.

## Purpose
Five prototype task beans, one per analysis kind, each scanning a single Redis instance with `SCAN` and aggregating a histogram. Four increment a sorted set in the application's own Redis; the big-key analysis writes rows to `instance_big_key`. They are created by `com.sohu.cache.task.tasks.AppKeyAnalysisTask` through `TaskService.addRedisServer*AnalysisTask` and are not meant to be enqueued directly. Touch this package to change sampling, throttling or bucketing of the key analyses.

## Key classes
| Class | Role |
|---|---|
| `RedisServerKeyTypeAnalysisTask` | Steps `init` → `checkIsRun` → `keyTypeAnalysis`. Pipelines `TYPE` per key; increments `cc:key:type:{appId}:{auditId}` by type name (`string`, `hash`, ...). No throttle. |
| `RedisServerBigKeyAnalysisTask` | Steps `init` → `checkIsRun` → `bigKeyAnalysis`. Pipelines `TYPE`, then the length command for the type (`STRLEN`/`HLEN`/`LLEN`/`SCARD`/`ZCARD`). Keys longer than `ConstUtils.STRING_MAX_LENGTH` (100 KB) or `ConstUtils.HASH/LIST/SET/ZSET_MAX_LENGTH` (50 000 elements) are batch-inserted into `instance_big_key` via `instanceBigKeyDao.batchSave`. 2 ms pause per batch. |
| `RedisServerKeyTtlAnalysisTask` | Steps `init` → `checkIsRun` → `keyTtlAnalysis`. Pipelines `TTL`; `-1` maps to `TtlTimeDistriEnum.BETWEEN_PERSIST_HOURS`, otherwise hours → `TtlTimeDistriEnum`; increments `cc:key:ttl:{appId}:{auditId}` with the enum value (`"24_120"`, ...). No throttle. |
| `RedisServerIdleKeyAnalysisTask` | Steps `init` → `checkIsRun` → `idleKeyAnalysis`. Pipelines `OBJECT IDLETIME`; seconds/3600 → `IdleTimeDistriEnum`; increments `cc:key:idle:{appId}:{auditId}`. 2 ms pause per batch. |
| `RedisServerKeyValueAnalysisTask` | Steps `init` → `checkIsRun` → `keyValueAnalysis`. Calls `MEMORY USAGE` per key (no pipeline) and buckets by `ValueSizeDistriEnum`; increments `cc:key:valueSize:{appId}:{auditId}` with the enum value (`"1024_2048"`, ...). No throttle. |

## How it's wired
`@Component("<SimpleName>") @Scope("prototype")`; `TaskServiceImpl` uses `XxxTask.class.getSimpleName()` as `class_name` for these five (there is no `TaskConstants` entry). They run on the task executor like any other task; `AppKeyAnalysisTask` waits for each with `TaskConstants.REDIS_SERVER_*_ANALYSIS_TIMEOUT` (3600 s, 10800 s for value size).

## Dependencies
- Uses: `com.sohu.cache.task` (`BaseTask`), `com.sohu.cache.task.constant` (`TaskConstants`, the three `*DistriEnum`, `RedisDataStructureTypeEnum`), `com.sohu.cache.task.entity.InstanceBigKey`, `com.sohu.cache.redis.RedisCenter` (`getAdminJedis`/`getJedis`, `isRun`), `com.sohu.cache.redis.AssistRedisService` (`zincrby`), `com.sohu.cache.dao` (`InstanceStatsDao`, `InstanceBigKeyDao`), `com.sohu.cache.util.ConstUtils` (result keys, thresholds), Guava `AtomicLongMap`, Jedis.
- Used by: `com.sohu.cache.task.tasks.AppKeyAnalysisTask`, `com.sohu.cache.task.impl.TaskServiceImpl`; the result zsets are read by `com.sohu.cache.web.controller.AnalysisController` and `AppKeyAnalysisTask.show*Result`.

## Notes
- Shared loop shape: `SCAN COUNT 100`, a log line at every 10 % of `dbsize`, break when the cursor returns to `0`. A `JedisRedirectionException` from a pipeline skips that batch; any other exception inside the loop is logged and the loop continues, so the step only ends when the cursor wraps to `0` and a lost connection shows up as repeated errors rather than an `ABORT`.
- Every task issues `READONLY` on its connection first. All but `RedisServerKeyValueAnalysisTask` use `redisCenter.getAdminJedis` (admin credentials); the value-size analysis uses `redisCenter.getJedis` with the app password.
- Results accumulate with `ZINCRBY`, so a re-run adds to the previous histogram; nothing in this package deletes the zsets.
- `RedisServerKeyTtlAnalysisTask`: a TTL outside every bucket is logged but still passed to `incrementAndGet(null)`.
- `RedisServerBigKeyAnalysisTask` drops keys whose `TYPE` is `none` (vanished between `SCAN` and `TYPE`) before measuring lengths, but then zips the length results (built from the filtered `HashMap`) with the original `keyList`/`typeList` by index, so the key, type and length recorded for a big key can be misaligned within a batch.
