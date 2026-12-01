# `com.sohu.cache.report` (cachecloud-custom)

Module: `cachecloud-custom` · interface for forwarding data collected by CacheCloud to an external system.

## Purpose
`ReportDataComponent` lets a deployment export the statistics CacheCloud gathers (client command and exception stats, Redis `INFO` snapshots, machine metrics, slow logs, latency events) to any external pipeline. `cachecloud-web` calls it synchronously, right after persisting the same data itself; the default implementation discards everything.

## Key classes
| Class | Role |
|---|---|
| `ReportDataComponent` | Six `void report*(Object msg)` methods: `reportCommandData`, `reportExceptionData`, `reportRedisInfoData`, `reportSlowLogData`, `reportLatencyData`, `reportMachineData`. |

Sub-package: `com.sohu.cache.report.impl` (`DefaultReportDataComponent`).

## How it's wired
Registered by `com.sohu.cache.DefaultCustomConfiguration` as `@Bean("reportDataComponent") @ConditionalOnMissingBean`. `cachecloud-web` injects it with plain `@Autowired` in `AppClientReportCommandServiceImpl`, `AppClientReportExceptionServiceImpl`, `RedisCenterImpl` and `MachineCenterImpl`.

## Dependencies
- Uses: nothing beyond `java.lang.Object`.
- Used by: `com.sohu.cache.client.service.impl.AppClientReportCommandServiceImpl` — `reportCommandData(List<AppClientCommandStatistics>)` after `batchSave`; `com.sohu.cache.client.service.impl.AppClientReportExceptionServiceImpl` — `reportExceptionData(List<AppClientExceptionStatistics>)` after `batchSave`; `com.sohu.cache.redis.impl.RedisCenterImpl` — `reportRedisInfoData(Map)` with keys `instanceInfo`, `collectTime`, `info`; `com.sohu.cache.machine.impl.MachineCenterImpl` — `reportMachineData(MachineStats)` after `mergeMachineStats`.

## Notes
- `reportSlowLogData` and `reportLatencyData` have no call site anywhere in `cachecloud-web`; an implementation must still provide them but receives no data from this code base.
- Parameters are typed `Object`; the runtime types are the entity/list classes listed above, so an implementation has to cast or use `instanceof`.
- Calls are synchronous on the caller's thread, in the same step that persists the data.
- There is no `com.sohu.cache.report` package in `cachecloud-web`.
