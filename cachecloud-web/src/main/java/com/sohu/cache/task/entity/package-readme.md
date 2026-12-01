# `com.sohu.cache.task.entity`

Module: `cachecloud-web` · MyBatis entities and JSON node POJOs for the task-flow engine and key analysis.

## Purpose
The Java representation of the `task_queue`, `task_step_flow`, `task_step_meta` and `instance_big_key` tables (Lombok `@Data`, registered as MyBatis type aliases so the mapper XML refers to them by simple name), the query bean for the task list page, and the small node POJOs that are serialised into `task_queue.param` to carry instance lists between steps. Touch it when adding a column to one of those tables or a field that must survive a step boundary.

## Key classes
| Class | Role |
|---|---|
| `TaskQueue` | Row of `task_queue` (`com.sohu.cache.dao.TaskQueueDao`). `className` = bean name; `param` (JSON, rewritten after every step) vs `initParam` (JSON, never changed after insert); `status`, `parentTaskId`, `executeIpPort`, `importantInfo`; `priority` (default 50, never changed) and `errorCode`/`errorMsg`/`taskNote` (never written after insert); timestamps. Derived: `getParamMap()` parses `param` with fastjson, `getPrettyParam()` re-indents it, `getStatusDesc()`, `getProgress()` (share of `SUCCESS`/`SKIP` steps, needs `taskStepFlowList` set), `getCostSeconds()` (only when `SUCCESS`), `isSuccess`/`isRunning`/`isAbort`. `taskStepFlowList` is not a column; `TaskController` fills it. |
| `TaskStepFlow` | Row of `task_step_flow` (`TaskStepFlowDao`): `taskId`, `stepName` (method name), `className`, `orderNo`, `status`, `log` (full stack trace when the step threw), `executeIpPort`, `childTaskId` (column exists but is only written by the unused `updateTaskStepFlowChildTaskId`), timestamps. `taskStepMeta` is a display-only attachment. `isSuccess`/`isSkip`/`getStatusDesc`/`getCostSeconds`. |
| `TaskStepMeta` | Row of `task_step_meta`: per class + step the `stepDesc`, `opsDevice` (运维建议, ops advice), `timeout` and `orderNo`. Joined onto `TaskStepFlow` by `TaskController` for the flow page. |
| `TaskSearch` | Query bean for `TaskController` `/manage/task/list`: `appId`, `className`, `status` (default -1 = any) and a `com.sohu.cache.web.util.Page`. |
| `InstanceBigKey` | Row of `instance_big_key` (`InstanceBigKeyDao`): one record per key above threshold found by `RedisServerBigKeyAnalysisTask` (`instanceId`, `appId`, `auditId`, `ip`, `port`, `role`, `bigKey`, `type`, `length`). `getLengthFormat()` prints a thousands-separated byte count for `string` and `N个元素` otherwise. |
| `RedisServerNode` | Not a table. Redis node carried in `param` JSON: `ip`, `port`, `role`, `maxmemory`, `masterHost`/`masterPort`/`masterName`, and `taskId` = id of the child task created for this node (0 until then). Parent tasks use `taskId > 0` to skip nodes already fanned out on a re-run. `isMaster`/`isSlave`, `getUniqKey`. |
| `RedisSentinelNode` | Not a table. Sentinel node (`ip`, `port`, `taskId`) carried in `param`. |
| `NutCrackerNode` | Not a table. twemproxy node (`ip`, `port`, `taskId`) carried in `param`. |

## How it's wired
No beans. Type aliases come from `spring/spring-mybatis.xml` (packages `com.sohu.cache.entity` and `com.sohu.cache.task.entity`); SQL is in `cachecloud-web/src/main/resources/mapper/TaskQueueDao.xml`, `TaskStepFlowDao.xml`, `TaskStepMetaDao.xml` and `InstanceBigKeyDao.xml`. Every `Date` getter/setter clones the value; `TaskStepMeta` additionally tolerates null.

## Dependencies
- Uses: `com.sohu.cache.task.constant` (`TaskQueueEnum`, `TaskStepFlowEnum`, `InstanceRoleEnum`, `RedisDataStructureTypeEnum`), `com.sohu.cache.web.util.Page`, fastjson, Lombok.
- Used by: `com.sohu.cache.task` (all), `com.sohu.cache.dao` (`TaskQueueDao`, `TaskStepFlowDao`, `TaskStepMetaDao`, `InstanceBigKeyDao`), `com.sohu.cache.web.controller` (`TaskController`, `AnalysisController`, `ImportAppController`), `com.sohu.cache.web.service` (`InstancePortService`/`InstancePortServiceImpl` generate the node POJOs), `com.sohu.cache.stats.instance.impl.InstanceDeployCenterImpl`.

## Notes
- `RedisServerNode.genHostAndPort()` and `PikaNode.genHostAndPort()` (`com.sohu.cache.task.constant`) return `masterHost:masterPort`, not the node's own address.
- `RedisServerNode.transferFromPika` has no callers.
- `task_step_meta` is never populated (see `com.sohu.cache.task`), so `TaskStepMeta` is always an empty object in the flow page.
