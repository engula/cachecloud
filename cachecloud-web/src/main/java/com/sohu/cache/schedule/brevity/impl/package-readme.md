# `com.sohu.cache.schedule.brevity.impl`

Module: `cachecloud-web` · The two alternative implementations of `BrevityScheduler`: resource-registry sync and minute-based dispatch of Redis-instance and machine collection.

## Purpose
Once a minute each (via the two jobs in `com.sohu.cache.schedule.brevity`) these classes (1) diff the set of Redis instances / machines in MySQL against a task registry and add/remove entries, and (2) for each `BrevityScheduleType` whose period divides the current minute, claim the registry entries that have not been collected in that minute, and call the matching collection service. "Claiming" is what makes it safe to run on several app nodes at once; where the registry and the claim live depends on the implementation chosen by `cachecloud.redis.enable`.

## Key classes
| Class | Role |
|---|---|
| `BrevitySchedulerImpl` | Registry in the assist Redis: hash `cc:brevity:schedule:<type>` (field `<type>_<host>_<port>`, value = fastjson of `BrevityScheduleTask`); claim via `SET cc:brevity:schedule:lock:<field> <oldVersion> NX EX 90`, released with `DEL` after the batch. Active when `cachecloud.redis.enable=true` (all four `application-*.yml` profiles set it). |
| `BrevitySchedulerImpl_Original` | Registry in MySQL table `brevity_schedule_resources`; claim via optimistic `update brevity_schedule_resources set version=? where id=? and version<?` (the comment calls it `primary-key+version 竞争`). Active when `cachecloud.redis.enable` is `false` or absent (`matchIfMissing=true`). |

## How it's wired
Both are `@Component`s picked up by the `@SpringBootApplication` scan and implement the same interface, so exactly one is active thanks to their mutually exclusive `@ConditionalOnProperty`. Each `@PostConstruct` registers the executor `AsyncThreadPoolFactory.BREVITY_SCHEDULER_POOL` (`brevity-scheduler-pool`, 10 core / 50 max threads, queue 2048) with `AsyncService.assemblePool`. Injected: `AsyncService`, `JdbcTemplate` (`spring/spring-data.xml`), `RedisCenter` and `MachineCenter` (`@Lazy`), `ServerStatusCollector` (`com.sohu.cache.server`); `BrevitySchedulerImpl` additionally `AssistRedisService` (`com.sohu.cache.redis`).

## Dependencies
- Uses: `JdbcTemplate` + `BeanPropertyRowMapper<BrevityScheduleTask>` to read `instance_info` (`status != 2 and type in (2,6,11,12)` — the `_Original` only `(2,6)`) and `machine_info` (`available = 1`); `ScheduleUtil.getLastCollectTime` (`com.sohu.cache.util`) to turn "now" into the previous minute as `yyyyMMddHHmm`, which is the `version`; `AsyncService`/`KeyCallable` (`com.sohu.cache.async`).
- Dispatch targets: `REDIS_INFO` → `RedisCenter.collectRedisInfo`, `REDIS_SLOWLOG` → `collectRedisSlowLog`, `REDIS_LATENCY` → `collectRedisLatencyInfo` (`com.sohu.cache.redis`); `MACHINE_INFO` → `MachineCenter.asyncCollectMachineInfo`, `MACHINE_MONITOR` → `asyncMonitorMachineStats` (`com.sohu.cache.machine`); `MACHINE_NMON` → `ServerStatusCollector.asyncFetchServerStatus` (`com.sohu.cache.server`).
- Used by: `com.sohu.cache.schedule.brevity.BrevitySchedulerJob` / `DispatcherBrevityScheduleJob`.

## Notes
- Period rule: a type runs when `version % minutes == 0`. Because `version` is `yyyyMMddHHmm`, that means "minute-of-hour divisible by `minutes`" (every minute for `minutes=1`, `:00/:05/...` for nmon, `:00/:20/:40` for slowlog and machine monitor). The list is shuffled, split into batches of 100, and each batch becomes one `KeyCallable("version:" + version)`; for the three machine types the dispatcher sleeps 5 s between batches.
- `AsyncServiceImpl.submitFuture` does not de-duplicate by key — the key is for logging only — so a slow minute simply queues more batches.
- `BREVITY_SCHEDULER_MAP` (`AtomicLongMap`, "type-version" → claimed count) is per JVM, cleared at the start of every `dispatcherTasks()` and only logged.
- In `BrevitySchedulerImpl`: `batchUpdate(...)` is the only reference to `brevity_schedule_resources` in that class and is never called (dead code left over from the `_Original`); `getOriginalNodesOfType` and `getOriginalMachinesOfType` are identical copies; `getNodeInfoByTask` / `getMachineInfoByTask` build SQL by string concatenation; the `instanceType` locals in `asyncSubTaskIds` are unused. The collection loop has no `catch` — an exception (e.g. NPE if a registry entry disappears between `hgetAll` and `hget`) aborts the rest of the batch and is only visible through the abandoned `Future`.
- In `BrevitySchedulerImpl_Original`: `getTaskIds`, `getNodeInfoByLockId` and `getMachineInfoByLockId` also concatenate SQL; `shouldRemoveNodesOfType` joins `instance_info` without the `type in (...)` filter.
- `BrevityScheduleTask` (`com.sohu.cache.entity`) is therefore not a `brevity_schedule_resources` row mapper in the live implementation: `BeanPropertyRowMapper` maps `instance_info` / `machine_info` projections (`ip host`, `port`, `type instanceType`) into it, and the JSON copy in Redis is the real registry.
