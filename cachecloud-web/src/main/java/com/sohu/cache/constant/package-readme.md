# `com.sohu.cache.constant`

Module: `cachecloud-web` · Application-wide enums, persisted codes and small status value objects.

## Purpose
Central home for the integer codes CacheCloud stores in MySQL (app/instance status, audit types, approval results, migration states, ...) and for the Redis INFO section names used as map keys when statistics are collected. Also holds a handful of mutable result/status POJOs and three plain constant holders. Touch it when adding a persisted enum value, a Redis stats key, or a new "operation result" type.

## Key classes
| Class | Role |
|---|---|
| `AppStatusEnum`, `AppDescEnum` | App lifecycle (`STATUS_INITIALIZE` 0, `STATUS_ALLOCATED` 1, `STATUS_PUBLISHED` 2, `STATUS_OFFLINE` 3, `STATUS_DENY` 4). `AppDescEnum` nests `AppTest` (0 prod / 1 test / 2 trial), `AppImportantLevel` (S/A/B/C), `AppPersistenceType` (0-3 aof/fsync policies) and `MaxmemoryPolicyType` (Redis eviction policies, lookup by type or name). |
| `AppAuditType`, `AppCheckEnum`, `AppAuditLogTypeEnum` | Audit request kinds (`APP_AUDIT` 0 ... `SCAN_CLEAN` 13, value 9 unused), approval state (`APP_PASS` 1, `APP_REJECT` -1, `APP_WATING_CHECK` 0, `APP_ALLOCATE_RESOURCE` 2) and audit-log entry kinds (1-10). |
| `AppUserTypeEnum`, `AppUserAlertEnum`, `UserLoginTypeEnum`, `ClientStatusEnum` | User type (admin 0 / regular 2 / none -1), per-user alert flag (0/1), login mechanism (session 1 / cookie 2), client version check result (1/0/-1). |
| `InstanceStatusEnum`, `ReshardStatusEnum`, `PipelineEnum`, `RedisConfigTemplateChangeEnum`, `DiagnosticTypeEnum`, `AppEnvNameEnum`, `ChmodEnum` | Instance state (`ALLOCATE` -1, `ERROR` 0, `GOOD` 1, `OFFLINE` 2, `FORGET` 3), reshard state (0-2), pipeline flag (0/1), config-template change kind (update/add/delete), diagnostic task kinds (scan, big key, idle key, hot key, delete key, slot analysis, scan clean), environment names, chmod letters. |
| `AppDataMigrateEnum`, `AppDataMigrateStatusEnum`, `RedisMigrateToolConstant`, `RedisShakeEnum` | Data-migration source types (0-4 redis-migrate-tool, 5-7 redis-shake), migration progress (`PREPARE` -1, `START` 0, `END` 1, `ERROR` 2, `FULL_END` 3), redis-migrate-tool INFO sections, redis-shake log keywords with Chinese descriptions. |
| `MachineInfoEnum`, `MachineConstant`, `AppTopology` | `MachineInfoEnum` nests `AvailableEnum`, `TypeEnum` (machine type 0/2/3/4/5), `DisTypeEnum` (centos/ubuntu), `MachineEnum` (host/container) and `MachineTypeEnum` (1/2/3); `MachineConstant` keys the machine stats info map; `AppTopology` keys the app topology map. |
| `RedisConstant`, `ValueSizeDistriEnum`, `TimeDimensionalityEnum`, `ErrorMessageEnum` | Redis INFO section names; value-size buckets (`type` 0-19, 14 kept for legacy data); minute/hour dimension; user-facing Chinese error messages. |
| `OperateResult`, `AppDataMigrateResult`, `ClusterOperateResult`, `DataFormatCheckResult`, `HorizontalResult`, `ImportAppResult`, `CommandResult` | Status+message value objects with `success()`/`fail(String)` factories (status 1/0; `OperateResult` uses a boolean instead). |
| `BaseConstant`, `EmptyObjectConstant`, `SymbolConstant`, `RedisExcludeCommand` | Millisecond durations and `WORD_SEPARATOR` (`char` 2), empty string/array, punctuation (`ENTER` = `System.lineSeparator()`), and the set of Redis commands dropped from command statistics. |

## How it's wired
Plain Java types with no Spring annotations, referenced statically. Enum accessors are inconsistent: `AppCheckEnum`, `AppAuditLogTypeEnum`, `AppUserTypeEnum`, `AppUserAlertEnum` and `ClientStatusEnum` expose `value()`; the rest use `getValue()`/`getStatus()`/`getType()`/`getIndex()`. Many enums build a static `Map` for lookup by code (`getByStatus`, `getByType`, ...).

## Dependencies
- Uses: `com.sohu.cache.util` (`StringUtil` in `DiagnosticTypeEnum`, `NumberUtil` in `ValueSizeDistriEnum`); commons-lang `NumberUtils` in `TimeDimensionalityEnum`.
- Used by: essentially every package under `com.sohu.cache`. Codes are persisted, e.g. `app_desc.status` holds `AppStatusEnum` and `instance_info.status` holds `InstanceStatusEnum` values (`mapper/InstanceDao.xml` filters on `status = 1`, `in (0,1)`, `!= 2`). `MachineConstant` is read only by `com.sohu.cache.machine.impl.MachineCenterImpl`; `RedisExcludeCommand` only by `com.sohu.cache.redis.impl.RedisCenterImpl`; `AppTopology` only by `com.sohu.cache.stats.app.impl.AppStatsCenterImpl`.

## Notes
- Not everything here is a constant: the seven result classes are mutable POJOs, and `BaseConstant`/`EmptyObjectConstant` have `public static` non-final fields.
- Dead code: `UserLoginTypeEnum` is referenced nowhere (only a comment in `ConstUtils` mentions it); `ChmodEnum` appears only in a commented-out line in `com.sohu.cache.task.BaseTask`; `RedisConstant.CollectTime` is unused (the stats code uses `ConstUtils.COLLECT_TIME` instead).
- Don't renumber: `AppAuditType` has no value 9, `MachineInfoEnum.TypeEnum` no value 1, and `ValueSizeDistriEnum` keeps `type` 14 ("above 500k") for old data.
- `RedisMigrateToolConstant.Keyspace` maps to the string `Group`, not `Keyspace`.
- `BaseConstant` duplicates `EmptyObjectConstant` (`EMPTY_STRING`, `EMPTY_STRING_ARRAY`) and `ConstUtils` duplicates the punctuation in `SymbolConstant`.
