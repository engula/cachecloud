# `com.sohu.cache.async`

Module: `cachecloud-web` · Named thread pools and the `AsyncService` facade for fire-and-forget work.

## Purpose
Defines the application's background-execution pools as static `ThreadPoolExecutor`s with stable names, and the `AsyncService` abstraction that lets services submit a `KeyCallable` to a pool by key. Use it when work must run off the request or Quartz thread: machine SSH collection, slow-log/latency persistence, client-report ingestion, task execution, async app deployment, cluster resharding, alert persistence.

## Key classes
| Class | Role |
|---|---|
| `AsyncService` | Facade: `submitFuture(poolKey, KeyCallable)` returns `boolean`, `submitFutureWithRst(...)` returns a `Future`, `assemblePool(key, executor)` registers a pool. Implementation in sub-package `com.sohu.cache.async.impl`. |
| `AsyncThreadPoolFactory` | Nine static pools; each name constant doubles as the pool key (table below). |
| `KeyCallable<V>` | `Callable` carrying a `key` string and a `cancel()` flag; subclasses implement `execute()`. The key is only used for logging on failure, there is no de-duplication. |
| `NamedThreadFactory` | Names threads `<prefix>-thread-N`, optional daemon flag; `getThreadPoolName()` returns the prefix including `-thread-`. |
| `CounterRejectedExecutionHandler` | Increments the static Guava `AtomicLongMap` `THREAD_POOL_REJECT_MAP` keyed by pool name, then rethrows `RejectedExecutionException`. |
| `KeyFuture<V>` | Pair of key + `Future`; unused. |

Sub-package: `com.sohu.cache.async.impl` (the `AsyncServiceImpl` bean).

## How it's wired
Nothing here is a bean. Pools are created eagerly as `public static final` fields (threads start lazily), all with `keepAlive` 0 ms:

| Pool key constant (value) | Thread prefix | core/max | Queue | Daemon | Rejection |
|---|---|---|---|---|---|
| `DEFAULT_ASYNC_POOL` (`async-pool`) | `async-pool-thread-` | 256/256 | `LinkedBlockingQueue` 1024 | yes | `CounterRejectedExecutionHandler` |
| `TASK_EXECUTE_POOL` (`task-execute-pool`) | `task-execute-pool-thread-` | 200/200 | 500 | yes | `CounterRejectedExecutionHandler` |
| `CLIENT_REPORT_POOL` (`client-report-pool`) | `client-report-pool-thread-` | 100/100 | `SynchronousQueue` | yes | `CounterRejectedExecutionHandler` |
| `REDIS_SLOWLOG_POOL` (`redis-slowlog-pool`) | `redis-slowlog-pool-thread-` | 30/30 | 256 | yes | `CounterRejectedExecutionHandler` |
| `MACHINE_POOL` (`machine-ssh-pool`) | `machine-ssh-pool-thread-` | 256/512 | 2048 | yes | default `AbortPolicy` |
| `APP_POOL` (`app-pool`) | `app-pool-thread-` | 10/10 | 256 | yes | default `AbortPolicy` |
| `BREVITY_SCHEDULER_POOL` (`brevity-scheduler-pool`) | `brevity-scheduler-pool-thread-` | 10/50 | 2048 | yes | `CounterRejectedExecutionHandler` |
| `RESHARD_PROCESS_POOL` (`redis-cluster-reshard`) | `redis-cluster-reshard-thread-` | 10/100 | 256 | **no** | `CounterRejectedExecutionHandler` |
| `ALERT_RECORD_POOL` (`alert-record-pool`) | `alert-record-pool-thread-` | 3/10 | 1024 | **no** | default `AbortPolicy` |

Who registers and feeds them (registration is `asyncService.assemblePool(...)` in a `@PostConstruct` unless noted):
- `TASK_EXECUTE_POOL`: `TaskServiceImpl` (`com.sohu.cache.task.impl`) and `InstanceManageController`; `TaskServiceImpl.executeNewTask` submits up to 20 `TaskQueue` executions per run, results go to the task tables via the task itself.
- `MACHINE_POOL`: `MachineCenterImpl` (`com.sohu.cache.machine.impl`) and `ServerStatusCollector` (`com.sohu.cache.server`); host stats collection/monitoring, nmon collection, and the `InstanceManageController` `/migrate` action.
- `REDIS_SLOWLOG_POOL`: `RedisCenterImpl`; batch-inserts slow logs and latency history and runs the per-instance stats diff (`RedisKeyCallable`, which writes through `InstanceStatsCenter`).
- `BREVITY_SCHEDULER_POOL`: `BrevitySchedulerImpl` / `BrevitySchedulerImpl_Original` (`com.sohu.cache.schedule.brevity.impl`); locks and dispatches brevity tasks into the assist Redis.
- `APP_POOL`: `AppServiceImpl`; `AppAutomationApiController` runs asynchronous app deployment on it.
- `CLIENT_REPORT_POOL`: `DealClientReportServiceImpl.init()` (bean from `com.sohu.cache.configuration.AppClientReportBean`, `initMethod = "init"`); saves client command/exception reports.
- `inspector-host-pool` / `inspector-app-pool`: not from the factory. `AbstractInspectHandler.init()` (XML `init-method` in `spring/spring-inspector.xml`) builds its own `ThreadPoolExecutor(10, 100, queue 1024, daemon)` and registers it.
- Direct `.execute(...)` bypassing `AsyncService`: `RESHARD_PROCESS_THREAD_POOL` (`AppDeployCenterImpl.startMigrateSlot`), `ALERT_RECORD_THREAD_POOL` (`AppAlertRecordServiceImpl`), `DEFAULT_ASYNC_THREAD_POOL` (`RedisCenterImpl` and `ImportAppController` `flushAll` loops).

`@Async` is not used in this package. It is enabled by `@EnableAsync` on `ApplicationStarter` and `AsynExecutorConfiguration`; the executor bean `asyncExecutor` (10/50/500, `CallerRunsPolicy`) lives in `com.sohu.cache.configuration`, and the only `@Async` methods are `RedisCenterImpl.findInstancePatternKeys` (bare `@Async`) and `AppAutoCapacityServiceImpl.checkAndExpandCapacity` (`@Async("asyncExecutor")`). Quartz uses its own `ThreadPoolTaskExecutor`s from `spring/spring-quartz.xml`.

## Dependencies
- Uses: Guava `AtomicLongMap`, commons-lang `StringUtils`, slf4j.
- Used by: `com.sohu.cache.task` (`BaseTask`, `TaskServiceImpl`), `com.sohu.cache.machine.impl`, `com.sohu.cache.server.ServerStatusCollector`, `com.sohu.cache.redis.impl.RedisCenterImpl`, `com.sohu.cache.schedule.brevity.impl`, `com.sohu.cache.web.service.impl` (`AppServiceImpl`, `MigrateServiceImpl`, `AppAlertRecordServiceImpl`), `com.sohu.cache.web.controller` (`BaseController`, `OperationController`, `InstanceManageController`, `AppAutomationApiController`, `ImportAppController`), `com.sohu.cache.client.service.impl.DealClientReportServiceImpl`, `com.sohu.cache.inspect.impl.AbstractInspectHandler`, `com.sohu.cache.stats.app.impl.AppDeployCenterImpl`. `InstanceStatsCenterImpl` (`com.sohu.cache.stats.instance.impl`) extends `KeyCallable` but submits to its own `ForkJoinPool(20)`.

## Notes
- Pool key naming is misleading: `MACHINE_POOL` is `"machine-ssh-pool"`, and `OperationController` submits with the key `DEFAULT_ASYNC_POOL` (`async-pool`), which nobody registers, so it logs `threadPoolKey=... not found` on every submit and runs on the default pool.
- `assemblePool` is `putIfAbsent`: a second registration (e.g. `TASK_EXECUTE_POOL` by both `TaskServiceImpl` and `InstanceManageController`, `MACHINE_POOL` by two beans) logs a warning and is ignored.
- Pools without `CounterRejectedExecutionHandler` (`machine-ssh-pool`, `app-pool`, `alert-record-pool`) use the JDK default `AbortPolicy`: a full queue throws `RejectedExecutionException` synchronously. `AsyncServiceImpl` catches it (returns `false`/`null`), but the direct `ALERT_RECORD_THREAD_POOL.execute(...)` calls in `AppAlertRecordServiceImpl` do not, so a rejected alert write propagates to the caller.
- `CounterRejectedExecutionHandler` casts the pool's `ThreadFactory` to `NamedThreadFactory` and counts under the `-thread-`-suffixed prefix (e.g. `async-pool-thread-`). Nothing in the code base reads `THREAD_POOL_REJECT_MAP`.
- Dead code: `KeyFuture` is unused; `KeyCallable.cancel()`/`isCancelled()` are never called.
- `com.sohu.cache.configuration.AsyncConfiguration` (`ForkJoinPool` bean) is unrelated to this package despite its name.
