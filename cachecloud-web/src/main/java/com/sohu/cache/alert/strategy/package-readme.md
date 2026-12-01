# `com.sohu.cache.alert.strategy`

Module: `cachecloud-web` · Per-metric threshold checks for Redis instance alerts (one strategy per alertable statistic).

## Purpose
Each class answers one question: given an `InstanceAlertConfig` rule and one minute of `StandardStats` for one instance, is the rule breached? A strategy returns `null` (no alert) or a list of `InstanceAlertValueResult` (one per breaching value, e.g. one per replica). Strategies are stateless, are not Spring beans, never talk to Redis or the DB, and never send anything. They are instantiated once in a static map in `com.sohu.cache.stats.instance.impl.InstanceAlertConfigServiceImpl` and called from its `dealInstanceAlert` every minute (Quartz `instanceAlertValueTrigger` → `com.sohu.cache.schedule.jobs.InstanceAlertValueJob`). Add a class here when you add a metric to `RedisAlertConfigEnum`, and register it in that static block.

## Key classes
| Class | Role |
|---|---|
| `AlertConfigStrategy` | Abstract base. Declares `checkConfig(InstanceAlertConfig, AlertConfigBaseData)`; provides the comparison helpers and stats accessors below. |
| `DefaultCommonAlertStrategy` | Fallback for any `alert_config` not listed in `RedisAlertConfigEnum`: reads the attribute *named by the config itself* from `infoJson` and picks double/long/string comparison by regex on the value. |

### Helpers in `AlertConfigStrategy`
- `isCompareLongRight` / `isCompareIntRight` / `isCompareDoubleRight` / `isCompareStringRight`: return `true` when the current value is **within** the configured bound, i.e. **no alert**. Compare type is `InstanceAlertCompareTypeEnum` (`1` less-than, `2` equal, `3` more-than, `4` not-equal). The string variant only implements equal / not-equal; with less-than or more-than it returns `true` (never alerts).
- `getValueFromRedisInfo(stats, attr)`: parses `StandardStats.infoJson` (the `INFO` output split into sections `Server`, `Clients`, `Memory`, `Persistence`, `Stats`, `Replication`, `CPU`, ...) and returns the first section member named `attr`. `infoJson` is re-parsed on every call.
- `getValueFromDiffInfo(stats, attr)`: flat lookup in `StandardStats.diffJson` (per-minute deltas of cumulative counters). `getValueFromClusterInfo(stats, attr)`: flat lookup in `clusterInfoJson` (`CLUSTER INFO`).
- `changeByteToMB`: integer `value / 1024 / 1024`.

### Concrete strategies
| Alert on | Class | Reads | Compare | Unit |
|---|---|---|---|---|
| Persistence | `AofCurrentSizeAlertStrategy` | info: `aof_current_size` | long, bytes→MB | `MB` |
| Persistence | `RdbLastBgsaveStatusAlertStrategy` | info: `rdb_last_bgsave_status` | string | — |
| Persistence | `LatestForkUsecAlertStrategy` | info: `latest_fork_usec` | long | — |
| Memory / clients | `MemFragmentationRatioAlertStrategy` | info: `mem_fragmentation_ratio`; skipped when `used_memory` < 500 MB | double | — (`otherInfo`: "内存使用为%s MB") |
| Memory / clients | `ClientBiggestInputBufAlertStrategy` | info: `client_biggest_input_buf` | long, bytes→MB | `MB` |
| Memory / clients | `ClientLongestOutputListAlertStrategy` | info: `client_longest_output_list` | long | — |
| Throughput / replication | `InstantaneousOpsPerSecAlertStrategy` | info: `instantaneous_ops_per_sec` | long | — |
| Throughput / replication | `MasterSlaveOffsetAlertStrategy` | info: `connected_slaves`, `master_repl_offset`, each `slaveN` line | double, per online replica | — (`otherInfo`: master offset, slave offset, `ip=..,port=..`) |
| Replication (per minute) | `MinuteSyncFullAlertStrategy` | diff: `sync_full` | long | — |
| Replication (per minute) | `MinuteSyncPartialErrAlertStrategy` | diff: `sync_partial_err` | long | — |
| Replication (per minute) | `MinuteSyncPartialOkAlertStrategy` | diff: `sync_partial_ok` | long | — |
| AOF (per minute) | `MinuteAofDelayedFsyncAlertStrategy` | diff: `aof_delayed_fsync` | long | — |
| Connections (per minute) | `MinuteRejectedConnectionsAlertStrategy` | diff: `rejected_connections` | long | — (**never registered**, see Notes) |
| Network (per minute) | `MinuteTotalNetInputMBytesAlertStrategy` | diff: `total_net_input_bytes` | long, bytes→MB | `MB` |
| Network (per minute) | `MinuteTotalNetOutputMBytesAlertStrategy` | diff: `total_net_output_bytes` | long, bytes→MB | `MB` |
| CPU (per minute) | `MinuteUsedCpuSysStrategy` | diff: `used_cpu_sys` | double | — |
| CPU (per minute) | `MinuteUsedCpuUserStrategy` | diff: `used_cpu_user` | double | — |
| CPU (per minute) | `MinuteUsedCpuSysChStrategy` | diff: `used_cpu_sys_children` | double | — |
| CPU (per minute) | `MinuteUsedCpuUserChStrategy` | diff: `used_cpu_user_children` | double | — |
| Cluster | `ClusterStateAlertStrategy` | cluster: `cluster_state` | string | — |
| Cluster | `ClusterSlotsOkAlertStrategy` | cluster: `cluster_slots_ok` | int | — |
| Any other `alert_config` | `DefaultCommonAlertStrategy` | info: attribute named by `instanceAlertConfig.getAlertConfig()` | auto (double / long / string) | — |

"info" = `infoJson`, "diff" = `diffJson`, "cluster" = `clusterInfoJson`. All concrete strategies return a single-element list except `MasterSlaveOffsetAlertStrategy` (one element per breaching replica).

## How it's wired
Plain classes — no `@Component`, no XML. `InstanceAlertConfigServiceImpl` builds a `static Map<RedisAlertConfigEnum, AlertConfigStrategy>` with one `new` instance per enum constant; an `alert_config` not found in `RedisAlertConfigEnum` is looked up under `other_default_common_config` → `DefaultCommonAlertStrategy`. Instances are shared, so they must stay stateless.

## Dependencies
- Uses: `com.sohu.cache.alert.bean.AlertConfigBaseData`; `com.sohu.cache.entity` (`InstanceAlertConfig`, `InstanceAlertValueResult`, `StandardStats`, `InstanceInfo`); `com.sohu.cache.redis.enums` (`RedisInfoEnum`, `RedisClusterInfoEnum`, `InstanceAlertCompareTypeEnum`); `com.sohu.cache.util.JsonUtil`; commons-lang `NumberUtils`; commons-collections `MapUtils`.
- Used by: `com.sohu.cache.stats.instance.impl.InstanceAlertConfigServiceImpl` only. That is also where results are sorted, recorded to `app_alert_record` as `AlertTypeEnum.INSTANCE_MINUTE_MONITOR`, rendered through `instanceAlert.ftl` / `appAlert.ftl` and mailed — the strategies know nothing about it.

## Notes
- **Confirmed copy/paste bug**: `InstanceAlertConfigServiceImpl` registers `RedisAlertConfigEnum.minute_rejected_connections` with `new RdbLastBgsaveStatusAlertStrategy()`. A `rejected_connections` rule therefore evaluates `rdb_last_bgsave_status` (a string such as `ok`); with the numeric compare type such a rule would normally use, `isCompareStringRight` reports "within bound", so the rule never fires. `MinuteRejectedConnectionsAlertStrategy` is never instantiated anywhere (dead code).
- The threshold is the DB row: `instance_alert_configs.alert_value` is a string, parsed with `NumberUtils.toLong/toInt/toDouble`. Check cadence (`check_cycle` / `last_check_time`), global-vs-app-vs-instance config precedence and offline skipping are all done by the caller; a strategy sees exactly one config and one instance.
- No recovery detection or silencing: a breached rule yields a result on every evaluation the caller makes; the only throttling is the caller's `check_cycle` gate.
- `MasterSlaveOffsetAlertStrategy` returns `null` from inside the replica loop as soon as one online replica is within bound, so later replicas are not evaluated. It also skips everything when `connected_slaves == 0`, so a master with no replicas never alerts on this metric.
- `MemFragmentationRatioAlertStrategy` dereferences `used_memory` without a null check; the NPE is swallowed by the caller's try/catch and treated as "no alert".
- `DefaultCommonAlertStrategy`'s class comment says "aof当前尺寸检测" (AOF current size), copied from `AofCurrentSizeAlertStrategy`; misleading.
- Byte→MB conversion truncates, so sub-megabyte values compare as `0` against an MB threshold.
