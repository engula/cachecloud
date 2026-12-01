# `com.sohu.cache.entity`

Module: `cachecloud-web` · Persistence model and shared value objects (Lombok `@Data` POJOs).

## Purpose
The module's data model: 43 classes are MyBatis parameter/result types mapped onto tables of the MySQL schema, 26 are query-result holders, search-parameter objects and in-memory VOs passed between services, jobs and Freemarker views, and 5 are unused. The package is one of the two MyBatis `typeAliasesPackage`s, so mapper XML under `resources/mapper` refers to these classes by simple name (`resultType="AppDesc"`). Mapping is annotation-free and relies on `mapUnderscoreToCamelCase`; many classes mix mapped columns with transient fields filled by SQL aliases, joins or in code.

## Key classes
| Class | Role |
|---|---|
| **Application, users, approvals** | |
| `AppDesc` | An application (one Redis deployment) with owner, status, alert settings and version; `app_desc`. Not columns: `typeDesc`, `versionName`, `isVersionUpgrade`, `bizGroup` (a `group_concat` over `app_biz`), `backupType`; column `password` is aliased to `pkey` |
| `AppToUser` | App-to-user ownership row; `app_to_user` |
| `AppUser` | Platform user (login, type, alert flag, `bizId`); `app_user`, also `@ApiModel` |
| `AppBiz` | Business group a user belongs to; `app_biz` (static factory `of`, `@ApiModel`) |
| `AppAudit` | Approval-workflow record (`type` per `AppAuditType`; `status` 0 pending / 1 approved / -1 rejected); `app_audit`; transient `appDesc`, `appAuditLog` |
| `AppAuditLog` | Approval log line; `app_audit_log`; transient `appUser` |
| `AppImport` | Record of importing an existing Redis deployment (instance list, password, step); `app_import` |
| `AppDataMigrateStatus` | Data-migration task record; `app_data_migrate_status` |
| `AppDataMigrateSearch` | Query criteria + `Page` for the migration list; parameter object, not table-backed |
| `AppSearch` | App-list filter criteria + `Page` for `AppDao`; not table-backed |
| `AppStatisticsSearch` | User / time-range criteria (`@Builder`) for `AppDao.getMonitorStatistics` / `getCapacityStatistics`; not table-backed |
| `AppInfoApi` | Request body of the app-creation API (Swagger `@ApiModel`); not table-backed |
| `AppCapacityMonitor` | Capacity expand/reduce schedule and history per app; `app_capacity_monitor` |
| `AppCapacityStatisticsResult` | Joined `app_desc` + `app_capacity_monitor` row (`AppDao.getCapacityStatistics`); not table-backed |
| `AppMonitorStatisticsResult` | Joined `app_desc` + `app_client_statistic_gather` row (`AppDao.getMonitorStatistics`); not table-backed |
| `AppTopMemFragRatio` | `AppDesc` + fragmentation aggregates (`AppStatsDao.getTopMemFragRatioApps`); not table-backed |
| `AppDailyData` | Daily digest per app; `app_daily`; transient `valueSizeDistributeCountMap`, `appDetailVO` |
| `AppAlertRecord` | Alert history row; `app_alert_record` |
| **Instance** | |
| `InstanceInfo` | A node of an application; `type` is `com.sohu.cache.task.constant.InstanceInfoEnum.InstanceTypeEnum` (redis, sentinel, pika, nutcracker, codis, ...); `instance_info`; `masterInstanceId`, `masterHost`, `masterPort`, `roleDesc`, `typeDesc`, `groupId` are not selected by `InstanceDao.xml` |
| `InstanceConfig` | Config-template entry per Redis version; `instance_config` |
| `InstanceAlertConfig` | Alert threshold per instance (`alertConfig`, `compareType`, `checkCycle`, `importantLevel`); `instance_alert_configs`; transient `instanceInfo` |
| `InstanceAlertValueResult` | Result of evaluating one alert config against one instance (current value, unit, `appDesc`); in-memory VO |
| `InstanceFault` | Instance fault record; `instance_fault` |
| `InstanceReshardProcess` | Cluster reshard slot-range progress; `instance_reshard_process`; transient source/target `InstanceInfo` |
| `InstanceSlotModel` | Slot distribution of one instance (host, port, slot lists); in-memory VO |
| `InstanceSlowLog` | Slow-log entry; `instance_slow_log` |
| `InstanceLatencyHistory` | Latency-event record; `instance_latency_history` (the class is only the `batchSave` parameter; reads of that table return aggregates) |
| `InstanceCommandStats` | Per-instance per-command series parsed from baseline stats; in-memory VO, no mapper references it |
| `InstanceMinuteStats` | `InstanceCommandStats` + `memFragmentationRatio`; in-memory VO built in `com.sohu.cache.stats.instance` |
| **Machine, server** | |
| `MachineInfo` | A host (ssh credentials, ip, room, mem/cpu/disk, `type`, `useType`, `k8sType`, `rack`, `available`); `machine_info`, also `@ApiModel` |
| `MachineMemStatInfo` | `machine_info` + applied/used memory and instance count (`MachineDao.getMachineInfoAndUsedInfo` and siblings); not table-backed |
| `MachineMemInfo` | Applied/used memory and disk for one machine; in-memory VO |
| `MachineStats` | Machine load snapshot (cpu, load, traffic, memory, disk); `machine_statistics`; transient `info`, `machineMemInfo`, `versionInfo`, `diskUsageMap`, `instanceCount` |
| `MachineInstanceStat` | Joined `instance_statistics` + `instance_info` row (`InstanceStatsDao.getMachineInstanceStatList`); not table-backed |
| `MachineRelation` | Container (pod) IP to real IP trace row with sync status and task id; `machine_relation` |
| `MachineRoom` | Data-center room (`ipNetwork`, `operator`, `status`); `machine_room`, reached only through the annotation-based `MachineRoomDao` |
| `OperationAlertValueResult` | Machine-level alert result (ip, `MachineInfo`, type, status, message); in-memory VO |
| `ServerInfo` | Host OS facts (dist, kernel, cpu model, `ulimit`, `nmon`); `server` |
| `ServerStatus` | Host metric sample (cpu / mem / net / disk columns, `cdate`/`ctime`); `server_stat` |
| **Statistics** | |
| `AppStats` | App-level minute/hour sample (hits, misses, memory, network, cpu, `usedDisk`); `app_minute_statistics`, `app_hour_statistics`; transient `commandStatsList` |
| `AppCommandStats` | Per-command sample (`Comparable`); `app_minute_command_statistics`, `app_hour_command_statistics` |
| `AppCommandGroup` | Command-name + count pair (`AppStatsDao.getAppCommandGroup`); not table-backed |
| `InstanceStats` | Instance-level sample (memory, items, connections, hits/misses, fragmentation, `usedDisk`); `instance_statistics`; transient `memUsePercent`, `isRun`, `infoMap` |
| `StandardStats` | Baseline `INFO` snapshot for one instance (`infoJson`, `diffJson`, `clusterInfoJson`); `standard_statistics`, `instance_minute_stats`; the `*Map` fields are derived |
| `ParamCount` | `param` / `count` / `url` triple for group-by results; in-memory VO |
| `TimeBetween` | Start/end range (epoch millis + `Date`); in-memory VO |
| `TimeDimensionality` | Chooses minute vs hour granularity for `AppStatsDao` queries (hour when the range is >= 48 h) and reformats begin/end as `yyyyMMddHHmm` / `yyyyMMddHH` |
| **Client-reported data** | |
| `AppClientStatisticGather` | Per-app client aggregate by gather time; `app_client_statistic_gather`; also the generic `resultType` for aggregates in six mappers |
| `AppClientCommandStatistics` | Per-command / per-client minute sample; `app_client_command_minute_statistics` (batch insert only) |
| `AppClientExceptionStatistics` | Client exception / connection / latency sample; `app_client_exception_minute_statistics` (batch insert only) |
| `AppClientExceptionStat` | Legacy client exception sample; `app_client_exception_minute_stat` (table absent from `3.3.sql`) |
| `AppClientCostTimeStat` | Legacy per-client command cost sample; `app_client_costtime_minute_stat` (absent from `3.3.sql`) |
| `AppClientCostTimeTotalStat` | Legacy app-level command cost sample; `app_client_costtime_minute_stat_total` (absent from `3.3.sql`) |
| `AppClientDataSizeStat` | Sizes of the client's in-memory collection maps; `app_client_datasize_minute_stat` (absent from `3.3.sql`) |
| `AppClientLatencyCommand` | Latency command sample (command, args, size, invoke time); `app_client_latency_command` (batch insert only) |
| `AppClientVersion` | Client version per app / client IP; `app_client_version_statistic` |
| `AppInstanceClientRelation` | Client IP to instance relation per day; `app_client_instance` (absent from `3.3.sql`) |
| `ClientInstanceException` | Exception count grouped by instance (`AppClientExceptionStatDao.getInstanceExceptionStat`); not table-backed |
| **Task, config, system** | |
| `ConfigRestartRecord` | Config-change restart record; `config_restart_record`; `page`, `logList`, `instanceIdList` are not columns |
| `DiagnosticTaskRecord` | Diagnostic task record (condition, key, cost); `diagnostic_task_record`; `formatCostTime`, `param1`, `param2` are not columns |
| `SystemConfig` | System config key / value / status / order; `system_config` |
| `SystemResource` | Installable software resource (a Redis distribution) with dir, url and push status; `system_resource`; cached in `com.sohu.cache.util.ConstUtils.REDIS_RESOURCE` |
| `RedisVersion` | Redis version descriptor (`name`, `dir`, `groups`, `resourceId`); not table-backed and never instantiated (see Notes) |
| `RedisVersionStat` | Per-version install / usage statistics wrapping a `SystemResource`; in-memory VO |
| `TriggerInfo` | Quartz trigger row plus `cron` from `QRTZ_CRON_TRIGGERS`; `QRTZ_TRIGGERS` |
| `BrevityScheduleTask` | Row type for `brevity_schedule_resources` (type, version, host, port); mapped by Spring's `BeanPropertyRowMapper` in `com.sohu.cache.schedule.brevity.impl.BrevitySchedulerImpl` over `JdbcTemplate`, not by MyBatis; `brevityScheduleType` / `instanceType` are extra |
| `DeployInfo`, `DeployInfoStat` | Deployment plan (type, node IPs, memory) and node counts for the deploy form; in-memory VOs |
| `LoginResult` | `LoginEnum` + `AdminEnum` outcome of a login; in-memory VO |
| **Unused** | |
| `AppClientValueDistriSimple`, `AppClientValueDistriStatTotal`, `DbPoolStat`, `ThreadPoolStat`, `TopologyExamResult` | Not referenced anywhere in the repository |

## How it's wired
- `typeAliasesPackage="com.sohu.cache.entity,com.sohu.cache.task.entity"` on `mysqlSessionFactory` (`spring/spring-mybatis.xml`) is what lets mapper XML use bare names; a number of statements spell out `com.sohu.cache.entity.X` instead, and `AppUserDao.getUserWithBizList` returns `com.sohu.cache.web.vo.AppUserVo`, which is outside both alias packages.
- No class carries MyBatis/JPA annotations; columns map to fields through `mapUnderscoreToCamelCase=true` (`mybatis-config.xml`) and explicit SQL aliases (`password "pkey"`, `mswap_free mswapFree`, `sum(...) as exceptionCount`). There are no `resultMap`s.
- The four batch-insert-only client entities (`AppClientCommandStatistics`, `AppClientExceptionStatistics`, `AppClientLatencyCommand`, `InstanceLatencyHistory`) never appear by name in any XML: the statements use `parameterType="list"` and `#{stat.<field>}`, so the link is only visible in the DAO interface signatures.
- Type aliases are registered by simple class name (`TypeAliasRegistry`), so a class in `com.sohu.cache.task.entity` with the same simple name as one here would be rejected when `mysqlSessionFactory` is built; today the two packages share no names.
- `BrevityScheduleTask` is the one "row" class not mapped by MyBatis at all: `com.sohu.cache.schedule.brevity.impl.BrevitySchedulerImpl` reads `brevity_schedule_resources` with `JdbcTemplate` + `BeanPropertyRowMapper`.

## Dependencies
- Uses: `lombok.Data` (every class), `io.swagger.annotations.ApiModel` / `ApiModelProperty` (`AppBiz`, `AppUser`, `AppInfoApi`, `MachineInfo`), `com.sohu.cache.web.util.Page` (`AppSearch`, `AppDataMigrateSearch`, `ConfigRestartRecord`), `com.sohu.cache.web.enums.LoginEnum` / `AdminEnum` (`LoginResult`), `com.sohu.cache.web.util.DateUtil` and `com.sohu.cache.dao.AppStatsDao` constants (`TimeDimensionality`), `com.sohu.cache.web.vo.AppDetailVO` (`AppDailyData`), `net.sf.json` / `com.alibaba.fastjson` `JSONObject` helpers (`AppAuditLog`, `BrevityScheduleTask`, `ConfigRestartRecord`, `InstanceAlertConfig`, `InstanceAlertValueResult`, `StandardStats`).
- Used by: `com.sohu.cache.dao` (all mapper signatures), `com.sohu.cache.web.service` / `web.controller` (nearly every class), `com.sohu.cache.stats.app` / `stats.instance` / `stats.admin`, `com.sohu.cache.task` / `task.impl` / `task.tasks`, `com.sohu.cache.client.service`, `com.sohu.cache.redis` / `redis.impl`, `com.sohu.cache.machine.impl`, `com.sohu.cache.alert` / `alert.impl` / `alert.strategy`, `com.sohu.cache.inspect.impl`, `com.sohu.cache.interceptor` (`AppUser`, `AppToUser`), `com.sohu.cache.schedule` (`TriggerInfo`, `TimeBetween`, `BrevityScheduleTask`), `com.sohu.cache.ssh` (`MachineStats`), Freemarker templates under `resources/templates` via the controllers' models.
- Used by: `com.sohu.cache.web.vo.AppUserVo` extends `AppUser` (adds `bizName`/`bizDesc`) and is the `resultType` of `AppUserDao.getUserWithBizList`.

## Notes
- Table names are not derivable from class names: `AppDesc` -> `app_desc`, `StandardStats` -> `standard_statistics`, `InstanceStats` -> `instance_statistics`, `InstanceAlertConfig` -> `instance_alert_configs`, `ResourceDao`'s entity is `SystemResource` -> `system_resource`, `ConfigDao`'s is `SystemConfig` -> `system_config`, `AppStats` / `AppCommandStats` each serve a minute and an hour table, `StandardStats` serves both `standard_statistics` and `instance_minute_stats`.
- Five entities map to tables that have no `CREATE TABLE` in any `cachecloud-web/sql/*.sql`: `AppClientExceptionStat`, `AppClientCostTimeStat`, `AppClientCostTimeTotalStat`, `AppClientDataSizeStat`, `AppInstanceClientRelation`.
- Not table-backed but returned by mappers (column aliases are the contract): `AppCapacityStatisticsResult`, `AppMonitorStatisticsResult`, `AppTopMemFragRatio`, `AppCommandGroup`, `ClientInstanceException`, `MachineMemStatInfo`, `MachineInstanceStat`; plus `AppClientStatisticGather`, which six different mappers reuse as a generic aggregate holder.
- Two different `RedisVersion` classes exist: this entity (never constructed anywhere in the repo; a `null` of this type is passed by `AppAutomationApiController` to `AppDeployCenter.checkAppDeployDetail4Api` and `saveAppInfoAndLog`) and a private nested `RedisVersion` inside `com.sohu.cache.stats.app.impl.AppDeployCenterImpl` that is the one actually built from a version string. `RedisConfigTemplateService` works with `SystemResource`, not with this entity.
- `AppClientValueDistriSimple`, `AppClientValueDistriStatTotal`, `DbPoolStat`, `ThreadPoolStat`, `TopologyExamResult` are dead code: no Java, XML or template references.
- `InstanceInfo` carries fields that look like columns but are not selected by `InstanceDao.xml` (`masterInstanceId`, `masterHost`, `masterPort`, `roleDesc`, `typeDesc`, `groupId`); conversely the `instance_info.parent_id` column has no field and is never selected. `app_desc.app_fsync_value` likewise has no field in `AppDesc`.
- `TriggerInfo` is the only entity mapped to a Quartz-owned table (`QRTZ_TRIGGERS`, uppercase column names) and is read-only.
- `TopologyExamResult`-style naming suggests persistence, but topology exam results are stored as columns on `app_client_statistic_gather` (`batchSaveTopologyExam`), not as rows of this class.
