# `com.sohu.cache.inspect`

Module: `cachecloud-web` · Contracts and Quartz entry point for the periodic "inspectors".

## Purpose
An **inspector** in this codebase is a scheduled health check over all managed Redis instances that either sends an alert (email/WeChat through the custom-module components, plus a row in `app_alert_record`) or takes a corrective action (flip an instance's status, trigger `BGREWRITEAOF`). This package holds the two interfaces — `Inspector` is one check, `InspectHandler` fans a list of checks over groups of instances — the parameter keys they exchange, and `InspectorJob`, the Quartz job that triggers a handler. The concrete checks are in `com.sohu.cache.inspect.impl`.

## Key classes
| Class | Role |
|---|---|
| `Inspector` | Interface: `boolean inspect(Map<InspectParamEnum, Object> paramMap)` — one check for one group of instances. |
| `InspectHandler` | Interface: `handle()` runs the configured inspector list over every group; `setInspectorList(List<Inspector>)`. |
| `InspectParamEnum` | Keys of the parameter map: `SPLIT_KEY` (grouping key — host IP for the host handler, `appId` for the app handler) and `INSTANCE_LIST` (`List<InstanceInfo>` of that group). |
| `InspectorJob` | `com.sohu.cache.schedule.jobs.CacheBaseJob` subclass. Reads `inspectorType` from the Quartz job data map, resolves `hostInspectHandler` or `appInspectHandler` by bean name from the `ApplicationContext` stored in the scheduler context, and calls `handle()`. |

## How it's wired
- Both triggers in `spring/spring-quartz.xml` point at one `inspectorJobDetail` (this `InspectorJob`) on the clustered `clusterScheduler`: `hostInspectorTrigger` cron `0 0/5 * * ? * *` with `inspectorType=host`; `appInspectorTrigger` cron `0 0/10 * ? * *` with `inspectorType=app`. The XML comment on the latter says "20分钟执行一次" (every 20 minutes); the cron is every 10.
- `InspectorJob.action` returns immediately when `EnvUtil.isDev(env)` is true, which covers the `test`, `test-sohu`, `local` and `local-sohu` profiles — under the default `local` profile no inspector runs.
- The handlers themselves are XML beans in `spring/spring-inspector.xml` (see `com.sohu.cache.inspect.impl`).

## Dependencies
- Uses: `com.sohu.cache.schedule.jobs.CacheBaseJob`; `com.sohu.cache.util.EnvUtil`; Spring `Environment` / `ApplicationContext` fetched from the Quartz scheduler context.
- Used by: `spring/spring-quartz.xml` (job class); `com.sohu.cache.inspect.impl` implements both interfaces.

## Notes
- An `Inspector` returning `false` makes the handler skip the remaining inspectors for that group (see `AbstractInspectHandler` in `com.sohu.cache.inspect.impl`); a thrown `Throwable` has the same effect because the handler catches it.
- `InspectParamEnum.value()` is never read anywhere; the map is keyed by the enum constants themselves.
- The job's "Done" log line names the handler (`InspectHandler.getClass().getSimpleName()`), not the individual inspectors; per-inspector failures are logged by the handler.
