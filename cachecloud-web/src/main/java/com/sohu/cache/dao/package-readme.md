# `com.sohu.cache.dao`

Module: `cachecloud-web` · MyBatis mapper interfaces: one Spring bean per DAO, all SQL for the platform's MySQL schema.

## Purpose
The 45 MyBatis mapper interfaces through which the platform reads and writes its MySQL schema: applications, users and approvals, Redis instances, machines, client-reported statistics, task-queue state and system configuration. Each interface is a plain Spring bean (no implementation class) whose statements live in a same-named XML mapper under `src/main/resources/mapper/`, with two annotation-based exceptions. Interfaces carry no logic and no transaction annotations; multi-row writes are batch `<foreach>` inserts, and many statistics reads return `Map`/`List<Map>` (or a shared entity) rather than a dedicated type.

## Key classes
| Class | Role |
|---|---|
| **Application, users, approvals** | |
| `AppDao` | Applications: `app_desc` CRUD and listings; dashboard aggregates join `app_to_user`, `app_user`, `app_biz`, `app_client_statistic_gather`, `app_capacity_monitor` |
| `AppToUserDao` | App-to-user ownership rows: `app_to_user` |
| `AppUserDao` | Platform users: `app_user` (`getUserWithBizList` joins `app_biz` and returns `com.sohu.cache.web.vo.AppUserVo`) |
| `AppBizDao` | Business groups a user belongs to: `app_biz` |
| `AppAuditDao` | App approval workflow records (apply / approve / reject): `app_audit` |
| `AppAuditLogDao` | Approval log lines: `app_audit_log` (one insert, one read) |
| `AppImportDao` | Imports of pre-existing Redis deployments: `app_import` |
| `AppDataMigrateStatusDao` | Data-migration task records: `app_data_migrate_status` |
| `AppCapacityMonitorDao` | Capacity expand/reduce schedule and history per app: `app_capacity_monitor` |
| `AppDailyDao` | Daily app digest: `app_daily` |
| `AppAlertRecordDao` | Alert history: `app_alert_record` (`save`/`batchSave` only) |
| **Instance** | |
| `InstanceDao` | Redis / sentinel / proxy node rows: `instance_info` (joins `app_desc`) |
| `InstanceConfigDao` | Config-template entries per Redis version: `instance_config` |
| `InstanceAlertConfigDao` | Alert thresholds per instance: `instance_alert_configs` |
| `InstanceFaultDao` | Instance fault records: `instance_fault` |
| `InstanceReshardProcessDao` | Cluster reshard slot-range progress: `instance_reshard_process` |
| `InstanceSlowLogDao` | Slow-log entries: `instance_slow_log` |
| `InstanceBigKeyDao` | Big-key samples: `instance_big_key`; item type is `com.sohu.cache.task.entity.InstanceBigKey` |
| `InstanceLatencyHistoryDao` | Latency-event history: `instance_latency_history` |
| **Machine, server** | |
| `MachineDao` | Hosts: `machine_info`; memory aggregates also read `machine_statistics`, `instance_statistics`, `instance_info` |
| `MachineStatsDao` | Machine load snapshots: `machine_statistics` |
| `MachineRelationDao` | Container (pod) IP to real IP trace rows: `machine_relation` |
| `MachineRoomDao` | Data-center rooms: `machine_room`; the only DAO with no XML, all four statements are annotations |
| `ServerStatusDao` | Host OS facts (`server`) and host metric series (`server_stat`); `getAllServerInfo` joins `machine_info` |
| **Statistics** | |
| `AppStatsDao` | App minute/hour stats and per-command stats: `app_minute_statistics`, `app_hour_statistics`, `app_minute_command_statistics`, `app_hour_command_statistics`; also defines `MINUTE_DIMENSIONALITY` / `HOUR_DIMENSIONALITY` constants |
| `InstanceStatsDao` | Instance stats: `instance_statistics` (joins `instance_info`) |
| `StandardStatsDao` | Baseline `INFO` snapshots and diffs: `standard_statistics`, `instance_minute_stats` (both written with `REPLACE INTO`) |
| **Client-reported data** | |
| `AppClientStatisticGatherDao` | Per-app client aggregates by gather time: `app_client_statistic_gather` (16 batch inserts, 15 of them `ON DUPLICATE KEY UPDATE`) |
| `AppClientCommandStatisticsDao` | Per-command / per-client minute stats: `app_client_command_minute_statistics` |
| `AppClientExceptionStatisticsDao` | Client exception, latency and connection stats: `app_client_exception_minute_statistics` |
| `AppClientLatencyCommandDao` | Latency command samples: `app_client_latency_command` |
| `AppClientVersionDao` | Client versions: `app_client_version_statistic` |
| `AppClientExceptionStatDao` | Legacy client exception stats: `app_client_exception_minute_stat` (table absent from `3.3.sql`) |
| `AppClientCostTimeStatDao` | Legacy per-client cost stats: `app_client_costtime_minute_stat` (absent from `3.3.sql`); not referenced outside this package |
| `AppClientCostTimeTotalStatDao` | Legacy app-level cost stats: `app_client_costtime_minute_stat_total` (absent from `3.3.sql`); not referenced outside this package |
| `AppClientReportDataSizeDao` | Sizes of the client's in-memory collection maps: `app_client_datasize_minute_stat` (absent from `3.3.sql`); not referenced outside this package |
| `AppInstanceClientRelationDao` | Client IP to instance relation per day: `app_client_instance` (absent from `3.3.sql`), `INSERT IGNORE` |
| **Task, config, system** | |
| `TaskQueueDao` | Task queue: `task_queue` (`com.sohu.cache.task.entity.TaskQueue`) |
| `TaskStepFlowDao` | Per-step execution flow of a task: `task_step_flow` |
| `TaskStepMetaDao` | Task step metadata: `task_step_meta` |
| `DiagnosticTaskRecordDao` | Diagnostic task records: `diagnostic_task_record` |
| `ConfigRestartRecordDao` | Config-change restart records: `config_restart_record` |
| `ConfigDao` | System config: `system_config` (list + update only) |
| `ResourceDao` | Installable software resources (Redis distributions): `system_resource`; `getAppUseRedis` counts `app_desc` by `version_id` |
| `QuartzDao` | Read-only view of the Quartz scheduler: `QRTZ_TRIGGERS` left join `QRTZ_CRON_TRIGGERS` |

## How it's wired
- MyBatis autoconfiguration is excluded in `com.sohu.cache.ApplicationStarter`; everything comes from `spring/spring-mybatis.xml`.
- `SqlSessionFactoryBean` `mysqlSessionFactory` (`primary="true"`) uses datasource `cacheCloudDB` (HikariCP, from `com.sohu.cache.configuration.DataSourceConfig`), `configLocation=classpath:mybatis-config.xml`, `typeAliasesPackage=com.sohu.cache.entity,com.sohu.cache.task.entity`, `mapperLocations=classpath:mapper/*.xml`.
- `MapperScannerConfigurer` with `basePackage=com.sohu.cache.dao` and `sqlSessionFactoryBeanName=mysqlSessionFactory` registers every interface here as a bean; callers inject them by type.
- `mybatis-config.xml` sets `mapUnderscoreToCamelCase=true`, `useGeneratedKeys=true`, `useColumnLabel=true`; there are no `resultMap`s, rows are mapped by column alias / camel-case matching onto `resultType` classes.
- 44 of the 45 interfaces have a `mapper/<DaoName>Dao.xml` with `namespace=com.sohu.cache.dao.<DaoName>Dao`. The two annotation exceptions: `MachineRoomDao` (all statements are `@Select`/`@Insert`/`@Delete`, no XML) and `AppDao.getVersionStat` (inline `@Select`, the only annotated method in an XML-backed DAO).
- No interface here declares `@Transactional`. A `transactionManager` (`DataSourceTransactionManager` on `cacheCloudDB`) is declared in `spring/spring-data.xml` without `<tx:annotation-driven/>`; the only `@Transactional` in the module is on `com.sohu.cache.task.impl.TaskServiceImpl`.
- The annotation-based machine DAOs live in `com.sohu.cache.machine`, not here.

## Dependencies
- Uses: `com.sohu.cache.entity` — parameter and result types (type aliases are the simple class names).
- Uses: `com.sohu.cache.task.entity` — `TaskQueue`, `TaskStepFlow`, `TaskStepMeta`, `InstanceBigKey` (second alias package).
- Uses: `com.sohu.cache.server.data.Server` — parameter type of `ServerStatusDao.saveServerStat` / `saveAndUpdateServerInfo`; `com.sohu.cache.web.vo.AppUserVo` — result of `AppUserDao.getUserWithBizList` (fully qualified in the XML).
- Uses: MySQL via `cacheCloudDB` — every statement; the `QRTZ_*` tables are owned by Quartz and only read here.
- Used by: `com.sohu.cache.web.service` / `web.controller` (most CRUD DAOs), `com.sohu.cache.stats.app` / `stats.instance` / `stats.admin` (stats and deploy centres), `com.sohu.cache.task` / `task.impl` / `task.tasks` (`TaskQueueDao`, `TaskStep*Dao`, `InstanceDao`, `AppDao`), `com.sohu.cache.client.service` (the seven `AppClient*Dao`s that are referenced), `com.sohu.cache.machine.impl`, `com.sohu.cache.redis.impl`, `com.sohu.cache.alert.impl`, `com.sohu.cache.inspect.impl`, `com.sohu.cache.schedule.impl` (`QuartzDao`), `com.sohu.cache.ssh` (`MachineDao`).
- Used by: `com.sohu.cache.schedule.jobs.Cleanup*Job` delete from the same tables with raw `JdbcTemplate` instead of these DAOs.

## Notes
- Naming chain is `XxxDao` -> `mapper/XxxDao.xml` -> entity `Xxx` -> table, but only by convention. Mismatches: `AppClientReportDataSizeDao` -> `AppClientDataSizeStat` / `app_client_datasize_minute_stat`; `AppInstanceClientRelationDao` -> `AppInstanceClientRelation` / `app_client_instance`; `ResourceDao` -> `SystemResource` / `system_resource`; `ConfigDao` -> `SystemConfig` / `system_config`; `AppStatsDao` writes four tables; `InstanceAlertConfigDao` -> plural table `instance_alert_configs`.
- `_stat` vs `_statistics` is a real trap: `StandardStats` maps to `standard_statistics`, `InstanceStats` to `instance_statistics`, but `AppStatsDao.getExceptionCount` and all of `AppClientExceptionStatDao` use `app_client_exception_minute_stat`, a table that does not exist in `3.3.sql` (only `app_client_exception_minute_statistics` does). `getExceptionCount` has no callers.
- Five tables referenced by mappers have no `CREATE TABLE` in any `cachecloud-web/sql/*.sql`: `app_client_costtime_minute_stat`, `app_client_costtime_minute_stat_total`, `app_client_datasize_minute_stat`, `app_client_instance`, `app_client_exception_minute_stat`.
- Interface methods with no statement and no annotation (a call would throw MyBatis `BindingException`): `AppDao.delete`, `MachineDao.getMachineList`, `ServerStatusDao.queryServerStatus`. The last one is called by `com.sohu.cache.web.service.impl.ServerDataServiceImpl.queryServerStatus`, which catches the exception and returns an empty list; the XML has an orphan `queryServerStat` select with the same signature instead.
- XML statements with no interface method (dead SQL): `AppClientStatisticGatherDao.xml` `getExpAppStatsByGatherTime`, `getFragRatioAppStatsByGatherTime`, `getLatencyAppStatsByGatherTime`, `getMemAlterAppStatsByGatherTime`; `AppDataMigrateStatusDao.xml` `getList`, `getRunningMigrateByIp`, `getMaxMigratePortByIp`; `InstanceDao.xml` `getAppInstanceInfo`; `MachineDao.xml` `getMachineMemStatInfoByIp`, `updateMachineType`; `ServerStatusDao.xml` `queryServerStat`.
- `AppClientStatisticGatherDao.xml`: `batchSave*` statements overwrite on conflict (`col = values(col)`), `batchAdd*` statements accumulate (`col = col + values(col)`); the plain `batchSave` is a plain multi-row `INSERT`.
- `AppClientStatisticGather` is the `resultType` for aggregate queries in six different mappers (`AppStatsDao`, `InstanceSlowLogDao`, `InstanceLatencyHistoryDao`, `AppClientCommandStatisticsDao`, `AppClientExceptionStatisticsDao`, its own); other aggregates return `hashmap`, so the column aliases in the SQL define the contract.
- `ServerStatusDao.xml` runs a `DELETE` inside a `<select id="deleteServerInfo">`; `QuartzDao.xml` uses `REGEXP` for the trigger search.
- Tables in `3.3.sql` with no DAO here: `brevity_schedule_resources` (raw `JdbcTemplate` in `com.sohu.cache.schedule.brevity.impl`) and the nine `QRTZ_*` tables other than `QRTZ_TRIGGERS` / `QRTZ_CRON_TRIGGERS` (managed by Quartz itself).
- Retention cleanup of the large stat tables is not done through these DAOs (except `StandardStatsDao.deleteStandardStatsLessCreatedTime`, `AppClientCommandStatisticsDao.cleanCommandStatisticsBeforeCurrentMin`, `AppClientCostTimeStatDao.deleteByIds`, `MachineStatsDao.deleteMachineStatsByIp`) but by `com.sohu.cache.schedule.jobs.CleanupDayAppClientStatJob`, `CleanupDayDimensionalityJob`, `CleanupMinuteDimensionalityJob` with raw SQL.
