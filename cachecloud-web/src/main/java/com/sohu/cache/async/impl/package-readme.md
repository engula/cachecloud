# `com.sohu.cache.async.impl`

Module: `cachecloud-web` · The single `AsyncService` bean.

## Purpose
Holds `AsyncServiceImpl`, the registry that maps pool keys to `ExecutorService`s and the submit logic used across the application. Touch it only to change submission semantics (fallback, error handling, shutdown).

## Key classes
| Class | Role |
|---|---|
| `AsyncServiceImpl` | `@Service` implementing `AsyncService`; keeps the `public final` `threadPoolMap` (`ConcurrentSkipListMap<String, ExecutorService>`), seeded with `default_thread_pool` -> `AsyncThreadPoolFactory.DEFAULT_ASYNC_THREAD_POOL`. |

## How it's wired
Picked up by component scan; injected (`@Autowired`/`@Resource`) into `BaseController`, `BaseTask`, `TaskServiceImpl`, `MachineCenterImpl`, `ServerStatusCollector`, `RedisCenterImpl`, `AppServiceImpl`, `MigrateServiceImpl`, `BrevitySchedulerImpl`/`BrevitySchedulerImpl_Original`, `InstanceManageController`, `DealClientReportServiceImpl` and `AbstractInspectHandler`. No XML.

- `assemblePool(key, executor)`: `putIfAbsent`; an existing entry wins and a warning is logged.
- `submitFuture(key, callable)`: looks up the key, falls back to the default pool with a warning, `submit`s, returns `true`; any exception (including `RejectedExecutionException`) is logged with `callable.getKey()` and returns `false`.
- `submitFutureWithRst(key, callable)`: same lookup, returns the `Future` or `null` on exception.
- `submitFutureWithRst(callable)` and `submitFuture(callable)`: always the default pool (used by `RedisCenterImpl.collectRedisInfo` and `MigrateServiceImpl.forceMigrate`).
- `destory()` (`@PreDestroy`, misspelled): `shutdown()` on every registered pool, then clears the map.

## Dependencies
- Uses: `com.sohu.cache.async` (interface, factory, `KeyCallable`).
- Used by: the producers listed under "How it's wired" in `com.sohu.cache.async`.

## Notes
- Pools that are only ever used via the static `AsyncThreadPoolFactory.X.execute(...)` (`RESHARD_PROCESS_THREAD_POOL`, `ALERT_RECORD_THREAD_POOL`) are never in the map and are not shut down by `destory()`.
- The `KeyCallable` key is not used for de-duplication; it only appears in the error log line.
