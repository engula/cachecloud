# `com.sohu.cache.task.constant`

Module: `cachecloud-web` · Constants and enums used by the task-flow engine and the task classes.

## Purpose
Holds the parameter keys that make up the `task_queue.param` JSON, the numeric status codes persisted in `task_queue`/`task_step_flow`, the bean-name constants that map a task class to its queue row, the per-task timeouts and limits, and the enums that describe instances, resources and the histogram buckets used by key analysis. Look here first when a step reads a parameter by string name or a status code must be decoded.

## Key classes
**Task-flow engine**
| Class | Role |
|---|---|
| `TaskConstants` | (1) Engine keys: `INIT_METHOD_KEY` = `"init"` (always the first step, re-run on every execution), `TASK_ID_KEY` = `"taskId"` (injected by `TaskServiceImpl`), `TASK_STEP_FLOW_ID` = `"taskStepFlowId"` (MDC key read by `com.sohu.cache.log.TaskFlowRecordAppender`). (2) ~50 JSON parameter keys written by `add*Task` and read in each task's `init()`: `appId`, `auditId`, `host`, `port`, `db_version`, `is_cluster`, `maxMemory`, `masterRedisServerNodes`, `redisServerNodes`/`redisSentinelNodes`/`nutCrackerNodes`, `redisServerMachineList`, `masterPerMachine`, `appDeployInfoList`, `sourceAppId`/`targetAppId`, `container_ip`, `resource_id`/`repository_id`, `user_info_key`, ... (the redis-port, codis, pika, memcache and migration keys belong to tasks that no longer exist). (3) `*_TIMEOUT` values in seconds passed to `waitTaskFinish`: installs 600, offlines 300, key analyses 3600 (`REDIS_SERVER_KEY_VALUE_SIZE_ANALYSIS_TIMEOUT` 10800, `RMT_SYNC_TIMEOUT` 4 h), `REDIS_SERVER_DIAGNOSTIC_TIMEOUT` 3600. (4) Bean-name constants `*_CLASS`/`*_TASK` = `XxxTask.class.getSimpleName()` for nine task classes; seven are used by `TaskServiceImpl` (`TOPOLOGY_EXAM_CLASS` and `MACHINE_EXAM_CLASS` have no users, the service derives those names with `Class.getSimpleName()`, as it does for the analysis, diagnostic and `OffLineAppTask` classes). (5) Limits checked in `init()`: `MAX_MEMORY_LIMIT` 10240 MB, `MAX_MASTER_PER_MACHINE` 50, `MAX_NUT_CRACK_PER_MACHINE` 50, `MAX_CODIS_PROXY_PER_MACHINE` 15. |
| `TaskQueueEnum` | `TaskStatusEnum` = `task_queue.status`: `NEW` 0, `RUNNING` 1, `ABORT` 2, `SUCCESS` 4, `READY` 5, `TERMINATE` 6 (3 is unused, 6 is never assigned). `TaskErrorCodeEnum` has only `RIGHT(0)`; `task_queue.error_code` is always 0. |
| `TaskStepFlowEnum` | `TaskFlowStatusEnum` = `task_step_flow.status` and the return type of every step method: `READY` 0, `RUNNING` 1, `ABORT` 2, `SUCCESS` 4, `SKIP` 5. Steps only return `SUCCESS`/`ABORT`; `SKIP` is set by the flow page's skip button via `TaskController.changeTaskFlowStatus`. |

**Instance metadata (`instance_info`)**
| Class | Role |
|---|---|
| `InstanceInfoEnum` | Holder of nested enums. `InstanceTypeEnum`: type id → directory `name` ("目录用，不要改", do not change): `NUTCRACKER` 1, `REDIS_CLUSTER` 2 `redis-cluster`, `CODIS_PROXY` 3, `PIKA` 4, `REDIS_SENTINEL` 5 `sentinel`, `REDIS_SERVER` 6 `redis`, `MEMCACHE` 7, `REDIS_MIGRATE_TOOL` 8, `CODIS_SERVER` 9, `CODIS_DASHBOARD` 10, `REDIS_PORT` 11. `InstanceStatusEnum` = `instance_info.status`: `NEW_STATUS` -1 ("元数据,没有真实实例"), `ERROR_STATUS` 0, `GOOD_STATUS` 1, `OFFLINE_STATUS` 2, `PAUSE_STATUS` 3. `RedisPortStatusEnum`, `RedisMigrateToolStatusEnum`, `InstanceWarnEnum` and `InstanceTempEumn` (sic) have no users. |
| `InstanceRoleEnum` | `instance_info.role`: `MASTER` 1, `SLAVE` 2, `SENTINEL` 3. |

**Key-analysis histogram buckets (the member strings of the app-Redis zsets)**
| Class | Role |
|---|---|
| `IdleTimeDistriEnum` | Idle-time buckets in hours, value `"start_end"`: `"-2147483648_0"` ("非法"), `"0_1"` ... `"720_2147483647"` ("30天以上"); `getRightIdleDistri(hours)`. Members of `cc:key:idle:{appId}:{auditId}`. |
| `TtlTimeDistriEnum` | Same buckets plus `"-1_-1"` ("不过期") for keys without TTL; `getRightTtlDistri`. Members of `cc:key:ttl:{appId}:{auditId}`. Contains a stray `main`. |
| `ValueSizeDistriEnum` | 18 `MEMORY USAGE` buckets in bytes, `type` 0–17: `"0_50"`, `"50_100"`, ... `"5120000_2147483647"` ("5MB以上"); `getRightSizeBetween`, `getByType`. Members of `cc:key:valueSize:{appId}:{auditId}`. |
| `RedisDataStructureTypeEnum` | `string`, `hash`, `list`, `set`, `zset`: the `TYPE` names counted by the key-type and big-key analyses and stored in `instance_big_key.type`. |

**Scan and clean (`AppScanCleanKeyTask` / `InstanceScanCleanKeyTask`)**
| Class | Role |
|---|---|
| `ScanCleanConstants` | Parameter keys: `operateType` = `OPERATE_ANALYSE` "0" (analyse only), `OPERATE_CLEAN` "1" (delete), `OPERATE_TTL_RESET` "2"; `nodes` = `NODE_TYPE_MASTER` `allMaster`, `NODE_TYPE_SLAVE` `allSlave` or an explicit `host:port` list; `pattern`; TTL filter `ttlMore` < TTL < `ttlLess`; reset range `ttlResetMore`..`ttlResetLess`; `perCount` (SCAN COUNT, default 100); `COMPARE_TYPE_LESS_THAN` 0 / `COMPARE_TYPE_MORE_THAN` 1; `REDIS_SCAN_CLEAN_TIMEOUT` 7200 s. `MAX_HANDLE_COUNT` is not read by the task. |

**Daily exams, machine sync, resources**
| Class | Role |
|---|---|
| `TopoloyExamContants` (sic) | Keys of the topology findings (`appId`, `type`, `status`, `desc`), app-type labels, `MessageFormat` templates and the finding texts: `MASTER_SLAVE_DESC` "主从节点分布同一台物理机", `SLAVE_NOT_EXIST` "主节点没有从节点", `NODESNUM_DESC` "集群节点分布在少于3台物理机", `CLUSTER_FAILOVER_DESC`, `NETSEGMENT_DESC`. |
| `MachineExamContants` (sic) | Memory-use thresholds by host size (`defult_memUseThreshold` 0.80 above 20 GB, `middle_memUseThreshold` 0.75 for 10–20 GB, `small_memUseThreshold` 0.70 up to 10 GB), `BASE_RATIO` 1.0 for CPU, and the result-map keys used by `MachineExamTask`. |
| `MachineSyncEnum` | Result of `InstanceDeployCenter.podChangeStatus`: `NO_CHANGE` 0, `SYNC_SUCCESS` 1, `SYNC_ABORT` 2, `SYNC_ERROR` 3, `SYNC_EXECUTING` 4. |
| `PushEnum` | `system_resource.ispush`: `NO` 0, `YES` 1, `NO_WITH_MODIFY` 2, `YES_WITH_MODIFY` 3, `COMPILEING` 4 (set by `PackCompileTask`). |
| `ResourceEnum` | `system_resource.type`: `ALL` 0, `Repository` 1, `SCRIPT` 2, `REDIS` 3, `SSHKEY` 4, `DOCKERFILE` 5, `DIR` 6, `TOOL` 7. |
| `PikaNode` | Not a constant: Lombok `@Data` POJO (`ip`, `port`, `role`, `masterHost`, `masterPort`, `masterName`) serialised into the params of the `addPika*Task` methods. |

## How it's wired
Plain `static final` fields and enums; no beans. `TaskConstants` imports task classes to derive bean names, so this package depends on `com.sohu.cache.task.tasks`, `.daily`, `.install` and `.resource` at compile time (the reverse of every other dependency in the task tree).

## Dependencies
- Uses: `com.sohu.cache.task.tasks`, `com.sohu.cache.task.tasks.daily`, `com.sohu.cache.task.tasks.install`, `com.sohu.cache.task.tasks.resource` (class references in `TaskConstants`), `com.sohu.cache.util.NumberUtil` (bucket lookup), Lombok.
- Used by: everything under `com.sohu.cache.task`. Outside the task tree: `InstanceInfoEnum`/`InstanceRoleEnum` (`com.sohu.cache.web.service`, `com.sohu.cache.redis.impl.RedisCenterImpl`, `com.sohu.cache.machine`, `com.sohu.cache.entity.InstanceInfo`, `com.sohu.cache.web.controller.InstanceManageController`), `ResourceEnum` (12 classes under `web`, `redis`, `machine`, `stats`), `MachineSyncEnum` (`com.sohu.cache.stats.instance`, `OperationController`), `PushEnum` (`ResourceController`, `ResourceServiceImpl`), `TopoloyExamContants` (`ToolServiceImpl`), the three `*DistriEnum` (`AnalysisController`), `TaskConstants` (`com.sohu.cache.log.TaskFlowRecordAppender`), `TaskQueueEnum` (`TotalManageController`, `InstanceDeployCenterImpl`). Unused outside: `TaskStepFlowEnum`, `MachineExamContants`, `PikaNode`, `RedisDataStructureTypeEnum`, `ScanCleanConstants`.

## Notes
- The column comments in `cachecloud-web/sql/3.3.sql` disagree with the enums: `task_queue.status` is documented as "0等待，1运行，2中断，3失败" and `task_step_flow.status` as "0未开始、1成功、2中断、3跳过、4失败", whereas the code uses 4 = `SUCCESS`, 5 = `READY`/`SKIP`, 6 = `TERMINATE`. The enums are authoritative.
- Parameter units are inconsistent: `ScanCleanConstants` TTLs are seconds; the `idleTime` params of `AppIdleKeyTask`/`InstanceIdleKeyTask` are days (`idleTime * 3600 * 24`), while `IdleTimeDistriEnum` buckets hours.
- Cloud VM integration adds `CLOUD_VM_*` parameter/resume keys (`cloudVmRequest`, `operationId`, `operationIds`, `vmIds`, `registeredIps`, `unregistered`, `deletedVmIds`, `force`), timeouts (`CLOUD_VM_PROVISION_TIMEOUT = 1800`, `CLOUD_VM_RELEASE_TIMEOUT = 600`), and bean-name constants (`CLOUD_VM_PROVISION_CLASS`, `CLOUD_VM_RELEASE_CLASS`).
