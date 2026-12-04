# 任务目录（Job & Step Catalog）

CacheCloud **全部 33 个已注册任务类型**及其有序步骤的完整索引。

配套文档：[云主机集成设计](2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md)（云主机任务）、
[适配器设计](2026-12-01-cloud-provider-adaptor-detailed-design.md)（适配器侧的异步操作，不在本目录范围内）。

> **保持同步**：在 `cachecloud-web/src/main/java/com/sohu/cache/task/tasks/**` 里新增/改名/重排任何步骤时，
> 必须同步更新本目录对应的表格。同步由脚本强制：
> `python3 cachecloud-web/script/e2e_job_catalog.py --suite catalog`
> （解析本文件与源码，逐个任务类比对步骤顺序，不一致即失败退出）。

---

## 快速索引

> 本目录索引的是 **任务类型**（`task_queue` 里的任务）。
> 扩容 / 缩容 / 加节点这类运维动作**不是任务类型**，见文末「非任务型运维流程」。

| 任务类 | 域 | 源码 | 触发入口（`TaskService`） | 步骤数 |
|---|---|---|---|---|
| `AppKeyAnalysisTask` | 应用部署 / 机器运维 | `task/tasks/AppKeyAnalysisTask.java` | `addAppKeyAnalysisTask` | 17 |
| `MachineSyncTask` | 应用部署 / 机器运维 | `task/tasks/MachineSyncTask.java` | `addMachineSyncTask` | 7 |
| `OffLineAppTask` | 应用部署 / 机器运维 | `task/tasks/OffLineAppTask.java` | `addOffLineAppTask` | 3 |
| `RedisClusterAppDeployTask` | 应用部署 / 机器运维 | `task/tasks/RedisClusterAppDeployTask.java` | `addRedisClusterAppTask` | 16 |
| `RedisSentinelAppDeployTask` | 应用部署 / 机器运维 | `task/tasks/RedisSentinelAppDeployTask.java` | `addRedisSentinelAppTask` | 19 |
| `RedisStandaloneAppDeployTask` | 应用部署 / 机器运维 | `task/tasks/RedisStandaloneAppDeployTask.java` | `addRedisStandaloneAppTask` | 13 |
| `TwemproxyAppDeployTask` | 应用部署 / 机器运维 | `task/tasks/TwemproxyAppDeployTask.java` | **无** | 19 |
| `RedisSentinelInstallTask` | 实例安装 | `task/tasks/install/RedisSentinelInstallTask.java` | `addRedisSentinelInstallTask` | 8 |
| `RedisServerInstallTask` | 实例安装 | `task/tasks/install/RedisServerInstallTask.java` | `addRedisServerInstallTask` | 8 |
| `PackCompileTask` | 资源编译 | `task/tasks/resource/PackCompileTask.java` | `addResourceCompileTask` | 6 |
| `RedisServerBigKeyAnalysisTask` | Redis 实例分析 | `task/tasks/analysis/RedisServerBigKeyAnalysisTask.java` | `addRedisServerBigKeyAnalysisTask` | 3 |
| `RedisServerIdleKeyAnalysisTask` | Redis 实例分析 | `task/tasks/analysis/RedisServerIdleKeyAnalysisTask.java` | `addRedisServerIdleKeyAnalysisTask` | 3 |
| `RedisServerKeyTtlAnalysisTask` | Redis 实例分析 | `task/tasks/analysis/RedisServerKeyTtlAnalysisTask.java` | `addRedisServerKeyTtlAnalysisTask` | 3 |
| `RedisServerKeyTypeAnalysisTask` | Redis 实例分析 | `task/tasks/analysis/RedisServerKeyTypeAnalysisTask.java` | `addRedisServerKeyTypeAnalysisTask` | 3 |
| `RedisServerKeyValueAnalysisTask` | Redis 实例分析 | `task/tasks/analysis/RedisServerKeyValueAnalysisTask.java` | `addRedisServerKeyValueAnalysisTask` | 3 |
| `AppBigKeyTask` | 诊断 | `task/tasks/diagnosticTask/AppBigKeyTask.java` | `addAppBigKeyTask` | 5 |
| `AppDelKeyTask` | 诊断 | `task/tasks/diagnosticTask/AppDelKeyTask.java` | `addAppDelKeyTask` | 5 |
| `AppHotKeyTask` | 诊断 | `task/tasks/diagnosticTask/AppHotKeyTask.java` | `addAppHotKeyTask` | 5 |
| `AppIdleKeyTask` | 诊断 | `task/tasks/diagnosticTask/AppIdleKeyTask.java` | `addAppIdleKeyTask` | 5 |
| `AppScanCleanKeyTask` | 诊断 | `task/tasks/diagnosticTask/AppScanCleanKeyTask.java` | `addAppScanCleanTask` | 5 |
| `AppScanKeyTask` | 诊断 | `task/tasks/diagnosticTask/AppScanKeyTask.java` | `addAppScanKeyTask` | 5 |
| `AppSlotAnalysisTask` | 诊断 | `task/tasks/diagnosticTask/AppSlotAnalysisTask.java` | `addAppSlotAnalysisTask` | 5 |
| `InstanceBigKeyTask` | 诊断 | `task/tasks/diagnosticTask/InstanceBigKeyTask.java` | `addInstanceBigKeyTask` | 3 |
| `InstanceDelKeyTask` | 诊断 | `task/tasks/diagnosticTask/InstanceDelKeyTask.java` | `addInstanceDelKeyTask` | 3 |
| `InstanceHotKeyTask` | 诊断 | `task/tasks/diagnosticTask/InstanceHotKeyTask.java` | `addInstanceHotKeyTask` | 3 |
| `InstanceIdleKeyTask` | 诊断 | `task/tasks/diagnosticTask/InstanceIdleKeyTask.java` | `addInstanceIdleKeyTask` | 3 |
| `InstanceScanCleanKeyTask` | 诊断 | `task/tasks/diagnosticTask/InstanceScanCleanKeyTask.java` | `addInstanceScanCleanKeyTask` | 4 |
| `InstanceScanKeyTask` | 诊断 | `task/tasks/diagnosticTask/InstanceScanKeyTask.java` | `addInstanceScanKeyTask` | 3 |
| `InstanceSlotAnalysisTask` | 诊断 | `task/tasks/diagnosticTask/InstanceSlotAnalysisTask.java` | `addInstanceSlotAnalysisTask` | 3 |
| `MachineExamTask` | 日常巡检 | `task/tasks/daily/MachineExamTask.java` | `addMachineExamTask` | 4 |
| `TopologyExamTask` | 日常巡检 | `task/tasks/daily/TopologyExamTask.java` | `addAppTopologyExamTask` | 4 |
| `CloudVmProvisionTask` | 云主机 | `task/tasks/cloud/CloudVmProvisionTask.java` | `addCloudVmProvisionTask` | 6 |
| `CloudVmReleaseTask` | 云主机 | `task/tasks/cloud/CloudVmReleaseTask.java` | `addCloudVmReleaseTask` | 6 |


---

## 图例

### 状态取值

| 表.字段 | 取值 | 含义 |
|---|---|---|
| `task_queue.status` | `NEW(0)` / `READY(5)` / `RUNNING(1)` / `ABORT(2)` / `SUCCESS(4)` / `TERMINATE(6)` | 任务整体状态；`FAIL(3)` 在枚举里被注释掉了，**不存在** |
| `task_step_flow.status` | `READY(0)` 准备 / `RUNNING(1)` 运行中 / `ABORT(2)` 中断 / `SUCCESS(4)` 成功 / `SKIP(5)` 跳过 | 单个步骤状态；`FAIL(3)` 同样被注释掉了 |
| `task_step_flow.order_no` | 1..N | 步骤在 `getTaskSteps()` 中的序号 |

> ⚠️ `cachecloud-web/sql/3.3.sql` 里这两列的 **注释是旧的**（写着「1成功 / 4失败」），
> 与 `TaskStatusEnum` / `TaskStepFlowEnum` 不一致。**以代码枚举为准**。

### 执行语义（`TaskServiceImpl.executeTask`）

| 概念 | 行为 |
|---|---|
| 步骤发现 | 步骤列表来自 `getTaskSteps()`；每步在 `task_step_flow` 建一行（唯一键 `uk_task_class_step = task_id + class_name + step_name`） |
| 步骤执行 | 反射调用**同名**方法（`getDeclaredMethod(stepName)`），方法必须返回 `TaskFlowStatusEnum`、无参 |
| 失败传播 | 任一步返回 `ABORT`（或抛异常）⇒ **立即 break**，后续步骤保持 `READY(0)`（**不会**被标成 SKIP），任务整体置 `ABORT(2)`，并触发企业微信通知 |
| 异常处理 | 步骤抛异常 ⇒ 该步 `ABORT(2)` + 完整堆栈写入 `task_step_flow.log` |
| 续跑（resume） | 重新执行同一任务时，`SUCCESS(4)` / `SKIP(5)` 的步骤被跳过，从**第一个未完成步骤**继续；`init` 例外，每次都重跑 |
| 任务成功判定 | 只有**最后执行到的步骤**返回 `SUCCESS` 时，任务才是 `SUCCESS(4)`；否则 `ABORT(2)` |
| 参数回写 | 每步结束后把 `paramMap` 序列化回 `task_queue.param`（供 UI 展示与续跑） |
| 消费者 | `TaskExecuteJob`（Quartz，`0/10 * * ? * *`）每 10 秒取一批 `NEW(0)` 任务执行（单批上限 20）；`GET /manage/task/execute?taskId=` 可立即触发单任务 |

## 应用部署 / 机器运维

### `AppKeyAnalysisTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/AppKeyAnalysisTask.java` · 步骤数 **17**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkAppParam` | 校验应用与实例参数（appId / 实例列表 / appDesc） |
| 3 | `createRedisServerKeyTypeTask` | 为每个实例创建「键类型分析」子任务 |
| 4 | `waitRedisServerKeyTypeFinish` | 等待「键类型分析」子任务完成并回收结果 |
| 5 | `showKeyTypeResult` | 汇总并落库键类型分布结果 |
| 6 | `createRedisServerBigKeyTask` | 为每个实例创建「大 key 分析」子任务 |
| 7 | `waitRedisServerBigKeyFinish` | 等待「大 key 分析」子任务完成并回收结果 |
| 8 | `createRedisServerKeyTtlTask` | 为每个实例创建「key TTL 分析」子任务 |
| 9 | `waitRedisServerKeyTtlFinish` | 等待「key TTL 分析」子任务完成并回收结果 |
| 10 | `showKeyTtlResult` | 汇总并落库 TTL 分布结果 |
| 11 | `createRedisServerIdleKeyTask` | 为每个实例创建「空闲 key 分析」子任务 |
| 12 | `waitRedisServerIdleKeyFinish` | 等待「空闲 key 分析」子任务完成并回收结果 |
| 13 | `showIdleKeyResult` | 汇总并落库空闲 key 分布结果 |
| 14 | `createRedisServerKeyValueSizeTask` | 为每个实例创建「value 体积分析」子任务 |
| 15 | `waitRedisServerKeyValueSizeFinish` | 等待「value 体积分析」子任务完成并回收结果 |
| 16 | `showKeyValueSizeResult` | 汇总并落库 value 体积分布结果 |
| 17 | `updateAudit` | 回写 app_audit 审计状态与结果 |

### `MachineSyncTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/MachineSyncTask.java` · 步骤数 **7**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkSourceMachineEnv` | 校验源机器 SSH 环境（连通性与口令） |
| 3 | `checkTargetMachineEnv` | 校验目标机器 SSH 环境（连通性与用户） |
| 4 | `startSyncData` | 在源/目标机器间启动 rsync 数据同步 |
| 5 | `checkDirMd5` | 校验同步目录的 md5 一致性 |
| 6 | `backupSourceData` | 备份源机器待同步目录 |
| 7 | `syncOver` | 收尾：回写 machine 的 realIp/关联关系与同步状态 |

### `OffLineAppTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/OffLineAppTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `executeOffLineApp` | 执行应用下线（摘流量 + 停实例） |
| 3 | `updateAppStatus` | 回写应用状态为已下线 |

### `RedisClusterAppDeployTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/RedisClusterAppDeployTask.java` · 步骤数 **16**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkResourceAllow` | 校验部署所需资源（安装包/目录）是否就绪 |
| 3 | `checkMachineConnect` | SSH 连通性检查（目标机器） |
| 4 | `updateMachineAllocateTrue` | 标记机器为「已分配」（占用） |
| 5 | `generateInstanceNodes` | 根据拓扑生成实例节点列表（主机/端口/角色） |
| 6 | `saveInstanceNodes` | 实例节点落库（redis_server） |
| 7 | `createRedisServerTask` | 为每个实例创建 redis-server 安装子任务 |
| 8 | `waitRedisServerFinish` | 等待全部 redis-server 安装子任务完成 |
| 9 | `setPasswd` | 下发实例密码（生成并写入 redis 认证） |
| 10 | `startRedisCluster` | 在首个主节点上执行 CLUSTER 组建 |
| 11 | `waitRedisClusterFinish` | 等待集群组建完成并核对分片状态 |
| 12 | `updateInstanceStatus` | 回写实例状态（GOOD / 异常等） |
| 13 | `deployCollection` | 部署采集器（stat / exporter） |
| 14 | `checkFullSync` | 校验主从全量同步完成 |
| 15 | `updateAudit` | 回写 app_audit 审计状态与结果 |
| 16 | `updateMachineAllocateFalse` | 释放机器的「已分配」标记 |

### `RedisSentinelAppDeployTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/RedisSentinelAppDeployTask.java` · 步骤数 **19**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkResourceAllow` | 校验部署所需资源（安装包/目录）是否就绪 |
| 3 | `checkMachineConnect` | SSH 连通性检查（目标机器） |
| 4 | `updateMachineAllocateTrue` | 标记机器为「已分配」（占用） |
| 5 | `generateInstanceNodes` | 根据拓扑生成实例节点列表（主机/端口/角色） |
| 6 | `saveRedisInstanceNodes` | Redis 实例节点落库 |
| 7 | `saveSentinelInstanceNodes` | Sentinel 实例节点落库 |
| 8 | `createRedisServerTask` | 为每个实例创建 redis-server 安装子任务 |
| 9 | `waitRedisServerFinish` | 等待全部 redis-server 安装子任务完成 |
| 10 | `setPasswd` | 下发实例密码（生成并写入 redis 认证） |
| 11 | `updateInstanceStatus` | 回写实例状态（GOOD / 异常等） |
| 12 | `configReplication` | 配置主从复制关系（REPLICAOF） |
| 13 | `createRedisSentinelTask` | 为每个哨兵创建 redis-sentinel 安装子任务 |
| 14 | `waitRedisSentinelFinish` | 等待全部 sentinel 安装子任务完成 |
| 15 | `updateSentinelInstanceStatus` | 回写 Sentinel 实例状态 |
| 16 | `deployCollection` | 部署采集器（stat / exporter） |
| 17 | `sentinelReset` | 重置 Sentinel 监控（重新纳入主节点） |
| 18 | `updateAudit` | 回写 app_audit 审计状态与结果 |
| 19 | `updateMachineAllocateFalse` | 释放机器的「已分配」标记 |

### `RedisStandaloneAppDeployTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/RedisStandaloneAppDeployTask.java` · 步骤数 **13**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkResourceAllow` | 校验部署所需资源（安装包/目录）是否就绪 |
| 3 | `checkMachineConnect` | SSH 连通性检查（目标机器） |
| 4 | `updateMachineAllocateTrue` | 标记机器为「已分配」（占用） |
| 5 | `generateInstanceNodes` | 根据拓扑生成实例节点列表（主机/端口/角色） |
| 6 | `saveInstanceNodes` | 实例节点落库（redis_server） |
| 7 | `createRedisServerTask` | 为每个实例创建 redis-server 安装子任务 |
| 8 | `waitRedisServerFinish` | 等待全部 redis-server 安装子任务完成 |
| 9 | `setPasswd` | 下发实例密码（生成并写入 redis 认证） |
| 10 | `updateInstanceStatus` | 回写实例状态（GOOD / 异常等） |
| 11 | `deployCollection` | 部署采集器（stat / exporter） |
| 12 | `updateAudit` | 回写 app_audit 审计状态与结果 |
| 13 | `updateMachineAllocateFalse` | 释放机器的「已分配」标记 |

### `TwemproxyAppDeployTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/TwemproxyAppDeployTask.java` · 步骤数 **19**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkResourceAllow` | 校验部署所需资源（安装包/目录）是否就绪 |
| 3 | `checkMachineConnect` | SSH 连通性检查（目标机器） |
| 4 | `updateMachineAllocateTrue` | 标记机器为「已分配」（占用） |
| 5 | `generateInstanceNodes` | 根据拓扑生成实例节点列表（主机/端口/角色） |
| 6 | `saveInstanceNodes` | 实例节点落库（redis_server） |
| 7 | `createRedisServerTask` | 为每个实例创建 redis-server 安装子任务 |
| 8 | `waitRedisServerFinish` | 等待全部 redis-server 安装子任务完成 |
| 9 | `configReplication` | 配置主从复制关系（REPLICAOF） |
| 10 | `createRedisSentinelTask` | 为每个哨兵创建 redis-sentinel 安装子任务 |
| 11 | `waitRedisSentinelFinish` | 等待全部 sentinel 安装子任务完成 |
| 12 | `createNutCrackerTask` | 为每个代理创建 NutCracker 安装子任务 |
| 13 | `waitNutCrackerFinish` | 等待全部 NutCracker 安装子任务完成 |
| 14 | `updateInstanceStatus` | 回写实例状态（GOOD / 异常等） |
| 15 | `deployCollection` | 部署采集器（stat / exporter） |
| 16 | `checkNutCrackerConfIsSame` | 校验 NutCracker 配置与目标一致 |
| 17 | `checkNutCrackerHashIsSame` | 校验 NutCracker 安装包与目标一致 |
| 18 | `updateAudit` | 回写 app_audit 审计状态与结果 |
| 19 | `updateMachineAllocateFalse` | 释放机器的「已分配」标记 |

## 实例安装

### `RedisSentinelInstallTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/install/RedisSentinelInstallTask.java` · 步骤数 **8**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsExist` | 检查实例是否已安装（幂等） |
| 3 | `prepareRelateDir` | 准备实例相关目录 |
| 4 | `prepareRelateBin` | 准备实例相关二进制 / 依赖 |
| 5 | `pushService` | 推送实例启动脚本 / 服务文件 |
| 6 | `pushConfig` | 推送实例配置文件 |
| 7 | `startServer` | 启动实例进程 |
| 8 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |

### `RedisServerInstallTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/install/RedisServerInstallTask.java` · 步骤数 **8**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsExist` | 检查实例是否已安装（幂等） |
| 3 | `prepareRelateDir` | 准备实例相关目录 |
| 4 | `prepareRelateBin` | 准备实例相关二进制 / 依赖 |
| 5 | `pushConfig` | 推送实例配置文件 |
| 6 | `pushService` | 推送实例启动脚本 / 服务文件 |
| 7 | `startServer` | 启动实例进程 |
| 8 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |

## 资源编译

### `PackCompileTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/resource/PackCompileTask.java` · 步骤数 **6**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkSshEnv` | 校验 SSH 环境可用性 |
| 3 | `compile` | 在编译容器内编译资源包 |
| 4 | `bakResource` | 备份原资源包 |
| 5 | `uploadResource` | 上传编译产物到资源仓库 |
| 6 | `compileOver` | 收尾：回写资源版本与编译结果 |

## Redis 实例分析

### `RedisServerBigKeyAnalysisTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/analysis/RedisServerBigKeyAnalysisTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `bigKeyAnalysis` |  |

### `RedisServerIdleKeyAnalysisTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/analysis/RedisServerIdleKeyAnalysisTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `idleKeyAnalysis` |  |

### `RedisServerKeyTtlAnalysisTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/analysis/RedisServerKeyTtlAnalysisTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `keyTtlAnalysis` |  |

### `RedisServerKeyTypeAnalysisTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/analysis/RedisServerKeyTypeAnalysisTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `keyTypeAnalysis` |  |

### `RedisServerKeyValueAnalysisTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/analysis/RedisServerKeyValueAnalysisTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `keyValueAnalysis` |  |

## 诊断

### `AppBigKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/AppBigKeyTask.java` · 步骤数 **5**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkAppParam` | 校验应用与实例参数（appId / 实例列表 / appDesc） |
| 3 | `createAppBigKeyTask` |  |
| 4 | `waitAppBigKeyTaskFinish` |  |
| 5 | `updateAudit` | 回写 app_audit 审计状态与结果 |

### `AppDelKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/AppDelKeyTask.java` · 步骤数 **5**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkAppParam` | 校验应用与实例参数（appId / 实例列表 / appDesc） |
| 3 | `createAppDelKeyTask` |  |
| 4 | `waitAppDelKeyTaskFinish` |  |
| 5 | `updateAudit` | 回写 app_audit 审计状态与结果 |

### `AppHotKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/AppHotKeyTask.java` · 步骤数 **5**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkAppParam` | 校验应用与实例参数（appId / 实例列表 / appDesc） |
| 3 | `createAppHotKeyTask` |  |
| 4 | `waitAppHotKeyTaskFinish` |  |
| 5 | `updateAudit` | 回写 app_audit 审计状态与结果 |

### `AppIdleKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/AppIdleKeyTask.java` · 步骤数 **5**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkAppParam` | 校验应用与实例参数（appId / 实例列表 / appDesc） |
| 3 | `createAppIdleKeyTask` |  |
| 4 | `waitAppIdleKeyTaskFinish` |  |
| 5 | `updateAudit` | 回写 app_audit 审计状态与结果 |

### `AppScanCleanKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/AppScanCleanKeyTask.java` · 步骤数 **5**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkAppParam` | 校验应用与实例参数（appId / 实例列表 / appDesc） |
| 3 | `createAppScanCleanKeyTask` |  |
| 4 | `waitAppScanCleanKeyTaskFinish` |  |
| 5 | `updateAudit` | 回写 app_audit 审计状态与结果 |

### `AppScanKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/AppScanKeyTask.java` · 步骤数 **5**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkAppParam` | 校验应用与实例参数（appId / 实例列表 / appDesc） |
| 3 | `createAppScanKeyTask` |  |
| 4 | `waitAppScanKeyTaskFinish` |  |
| 5 | `updateAudit` | 回写 app_audit 审计状态与结果 |

### `AppSlotAnalysisTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/AppSlotAnalysisTask.java` · 步骤数 **5**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkAppParam` | 校验应用与实例参数（appId / 实例列表 / appDesc） |
| 3 | `createAppSlotAnalysisTask` |  |
| 4 | `waitAppSlotAnalysisTaskFinish` |  |
| 5 | `updateAudit` | 回写 app_audit 审计状态与结果 |

### `InstanceBigKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/InstanceBigKeyTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `bigKey` | 执行大 key 分析 |

### `InstanceDelKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/InstanceDelKeyTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `delKey` | 执行 key 删除 |

### `InstanceHotKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/InstanceHotKeyTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `hotKey` | 执行热 key 分析 |

### `InstanceIdleKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/InstanceIdleKeyTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `idleKey` | 执行空闲 key 分析 |

### `InstanceScanCleanKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/InstanceScanCleanKeyTask.java` · 步骤数 **4**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `analyseKeyMatch` | 分析待清理 key 与业务 key 的匹配规则 |
| 3 | `scanClean` | 执行扫描与清理 |
| 4 | `scanResetTtl` | 把命中规则的 key TTL 重置 |

> **条件步骤**：本任务的步骤随 `operateType` 参数变化，`getTaskSteps()` 里是三个互斥分支：
> `0`（仅分析）→ `init` + `analyseKeyMatch`；`1`（分析清理）→ `init` + `scanClean`；
> `2`（重置 TTL）→ `init` + `scanResetTtl`。
> 下面表格列的是三个分支的并集——**实际跑哪几步取决于任务参数**，目录校验脚本按并集比对。

### `InstanceScanKeyTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/InstanceScanKeyTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `scanKey` | 执行 key 扫描 |

### `InstanceSlotAnalysisTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/diagnosticTask/InstanceSlotAnalysisTask.java` · 步骤数 **3**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkIsRun` | 判断本次分析/诊断是否需要执行（规模或开关判定） |
| 3 | `slotAnalysis` | 执行 slot 分布分析 |

## 日常巡检

### `MachineExamTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/daily/MachineExamTask.java` · 步骤数 **4**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `prepareAppParam` | 准备巡检参数（应用 / 机器范围） |
| 3 | `executeMachineExam` | 执行机器巡检（容量 / 负载等） |
| 4 | `showMachineExamResult` | 汇总并落库机器巡检结果 |

### `TopologyExamTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/daily/TopologyExamTask.java` · 步骤数 **4**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `prepareAppParam` | 准备巡检参数（应用 / 机器范围） |
| 3 | `executeAppTopologyExam` | 执行应用拓扑巡检 |
| 4 | `showAppTopologyExamResult` | 汇总并落库拓扑巡检结果 |

## 云主机

### `CloudVmProvisionTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/cloud/CloudVmProvisionTask.java` · 步骤数 **6**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `submitProvision` | 向适配器提交云主机创建（POST /v1/vms），记录 operationId / vmIds |
| 3 | `waitOperation` | 长轮询适配器操作直到终态（GET /v1/operations/{id}） |
| 4 | `checkSsh` | 以 CacheCloud 的全局 SSH 身份真实登录虚机，校验可管理性 |
| 5 | `registerMachine` | 把虚机登记进主机池（machine_info + machine_room） |
| 6 | `showResult` | 输出任务结果摘要 |

### `CloudVmReleaseTask`

源码：`cachecloud-web/src/main/java/com/sohu/cache/task/tasks/cloud/CloudVmReleaseTask.java` · 步骤数 **6**

| Seq | 步骤方法 | 作用 |
|---|---|---|
| 1 | `init` | 解析任务参数、校验入参并初始化上下文（每个任务的第 1 步，恒定执行） |
| 2 | `checkNoInstances` | 校验机器上已无运行中的实例（有则中止释放） |
| 3 | `unregisterMachine` | 从主机池注销虚机（machine_info 下线 + 回写 host_pool_status） |
| 4 | `deleteVm` | 请求适配器删除云主机（POST /v1/vms/{id}/delete） |
| 5 | `waitOperation` | 长轮询适配器操作直到终态（GET /v1/operations/{id}） |
| 6 | `showResult` | 输出任务结果摘要 |

---

## 任务触发入口与父子关系

索引里的「触发入口」只写了 `TaskService` 的方法名。这里补上**谁调用它**，
以及**父任务如何派生子任务**——排查「任务为什么没跑起来」时，两张表都要看。

### 谁触发哪个任务

| 触发源 | 入口方法 | 目标任务 |
|---|---|---|
| `AppManageController`（应用审批后分配资源，`:695-712`） | `addRedisClusterAppTask` | `RedisClusterAppDeployTask` |
| 同上 | `addRedisSentinelAppTask` | `RedisSentinelAppDeployTask` |
| 同上 | `addRedisStandaloneAppTask` | `RedisStandaloneAppDeployTask` |
| 同上 | `addTwemproxyAppTask` | `TwemproxyAppInstallTask` ⚠️ 类不存在 ⇒ 点了就 ABORT |
| 同上 | `addPikaSentinelAppTask` | `PikaSentinelInstallTask` ⚠️ 类不存在 ⇒ 点了就 ABORT |
| 同上 | `addTwemproxyPikaTask` | `TwemproxyPikaInstallTask` ⚠️ 类不存在 ⇒ 点了就 ABORT |
| `ResourceController`（推送资源，`:232`） | `addResourceCompileTask` | `PackCompileTask` |
| `AnalysisController`（键值分析，`:163`） | `addAppKeyAnalysisTask` | `AppKeyAnalysisTask` |
| `AppToolController`（应用工具，`:164-191`） | `addAppScanKeyTask` | `AppScanKeyTask` |
| 同上 | `addAppBigKeyTask` | `AppBigKeyTask` |
| 同上 | `addAppIdleKeyTask` | `AppIdleKeyTask` |
| 同上 | `addAppHotKeyTask` | `AppHotKeyTask` |
| 同上 | `addAppDelKeyTask` | `AppDelKeyTask` |
| 同上 | `addAppSlotAnalysisTask` | `AppSlotAnalysisTask` |
| 同上 | `addAppScanCleanTask` | `AppScanCleanKeyTask` |
| `ExamToolController`（巡检工具，`:51` / `:64`） | `addAppTopologyExamTask` | `TopologyExamTask` |
| 同上 | `addMachineExamTask` | `MachineExamTask` |
| `MachineManageController:86`、`InstanceDeployCenterImpl:461`（机器数据同步） | `addMachineSyncTask` | `MachineSyncTask` |
| `AppDeployCenterImpl:332`（应用下线） | `addOffLineAppTask` | `OffLineAppTask` |
| `CloudVmServiceImpl:481` / `:489`（云主机管理） | `addCloudVmProvisionTask` | `CloudVmProvisionTask` |
| 同上 | `addCloudVmReleaseTask` | `CloudVmReleaseTask` |

剩下 34 个 `TaskService` 入口点在仓库内**没有任何调用方**（全部是 Pika / Codis / Memcache / NutCracker /
Twemproxy 旧链路 / Rebuild / Failover / Stop 之类），详见「死路径与孤儿类」。

### 父任务派生子任务

| 父任务 | 派生子任务数 | 子任务（每个实例 / 节点各建一个） |
|---|---|---|
| `AppBigKeyTask` | 1 | `InstanceBigKeyTask` |
| `AppDelKeyTask` | 1 | `InstanceDelKeyTask` |
| `AppHotKeyTask` | 1 | `InstanceHotKeyTask` |
| `AppIdleKeyTask` | 1 | `InstanceIdleKeyTask` |
| `AppKeyAnalysisTask` | 5 | `RedisServerBigKeyAnalysisTask`、`RedisServerIdleKeyAnalysisTask`、`RedisServerKeyTtlAnalysisTask`、`RedisServerKeyTypeAnalysisTask`、`RedisServerKeyValueAnalysisTask` |
| `AppScanCleanKeyTask` | 1 | `InstanceScanCleanKeyTask` |
| `AppScanKeyTask` | 1 | `InstanceScanKeyTask` |
| `AppSlotAnalysisTask` | 1 | `InstanceSlotAnalysisTask` |
| `RedisClusterAppDeployTask` | 1 | `RedisServerInstallTask` |
| `RedisSentinelAppDeployTask` | 2 | `RedisSentinelInstallTask`、`RedisServerInstallTask` |
| `RedisStandaloneAppDeployTask` | 1 | `RedisServerInstallTask` |
| `TwemproxyAppDeployTask` | 2 | `RedisSentinelInstallTask`、`RedisServerInstallTask`（另有 `NutCrackerInstallTask` ⚠️ 类不存在，该步必然失败） |
子任务以 `task_queue.parent_task_id` 关联父任务。父任务的典型形态是
「**批量建子任务 → 轮询等待子任务全部 SUCCESS → 继续下一步**」，
对应步骤名成对出现（如 `createRedisServerTask` / `waitRedisServerFinish`）。
所以排查时要看**两层** `task_step_flow`：父任务的 `waitXxxFinish` 显示成功，
子任务仍可能有个别是 ABORT——那正是父任务被整体判失败的原因。

## 非任务型运维流程（不在 `task_queue` 内）

有一批运维动作**不是任务类型**：它们不产生 `task_queue` 记录、不产生 `task_step_flow` 步骤，
而是由 Web 请求直接触发、或跑在独立线程池里，进度落在各自的业务表上。
所以「扩容 / 缩容 / 改配置」在上面的任务清单里**找不到对应任务**——这属于设计如此，不是遗漏。
排查这类问题时必须知道它们的存在，否则会得出「什么都没发生」的错误结论。

### 审批驱动的运维流程总览

CacheCloud 的运维动作大多先落一条 `app_audit` 审批单，审批通过后才执行。
审批类型见 `com/sohu/cache/constant/AppAuditType.java`：

| 审批类型 | 申请入口 | 审批后执行 | 是任务？ | 进度落点 |
|---|---|---|---|---|
| `APP_AUDIT(0,"申请集群")` | `/manage/app/apply` | `AppManageController:695-712` → 部署任务：`RedisClusterAppDeployTask` / `RedisSentinelAppDeployTask` / `RedisStandaloneAppDeployTask`（同分支的 Pika / Twemproxy 入口是死路径） | ✅ | `task_step_flow` |
| `APP_SCALE(1,"集群容量变更")` | `/manage/app/scale` | `AppDeployCenterImpl.verticalExpansion`（`:399`）→ `CONFIG SET maxmemory` + `CONFIG REWRITE`，回写 `instance_info.mem` | ❌ | `app_audit` + `instance_info` |
| `APP_MODIFY_CONFIG(2,"集群修改配置")` | `/manage/app/changeAppConfig`、`/manage/app/changeAppMonitorConfig` | `AppManageController./addAppConfigChange` → `AppDeployCenterImpl.modifyAppConfig`（`:336`）→ `RedisDeployCenterImpl.modifyAppConfig`（`:904`） | ❌ | `app_audit` |
| `INSTANCE_MODIFY_CONFIG(4,"实例修改配置")` | `/manage/app/changeInstanceConfig` | **无执行路径**：审批单会创建（`AppController:1726`），但全仓库没有任何代码在审批后应用它 | ⚠️ 死流程 | `app_audit`（永远停在审批态） |
| `APP_MONITOR_CONFIG(5,"全局报警配置修改")` | 无 | 枚举里有，实现里找不到对应审批入口 | ⚠️ 未实现 | — |
| `KEY_ANALYSIS(6,"键值分析")` | `AnalysisController:78` | `AnalysisController:163` → `AppKeyAnalysisTask`（再派发 5 个实例级分析子任务） | ✅ | `task_step_flow` |
| `FLUSHALL_DATA(7,"清理数据")` | 应用工具页 | `AppToolController:186` → `AppDelKeyTask`；另有 `AppDeployCenterImpl.cleanAppData` 直接清空（`:495`） | ✅ / ❌ 混用 | `task_step_flow` / 无 |
| `APP_DIAGNOSTIC(8,"应用诊断")` | `AppToolController:152` | `AppToolController:164-191` → `AppScanKeyTask` / `AppBigKeyTask` / `AppIdleKeyTask` / `AppHotKeyTask` / `AppDelKeyTask` / `AppSlotAnalysisTask` / `AppScanCleanKeyTask` | ✅ | `task_step_flow` |
| `APP_OFFLINE(10,"应用下线")` | `/manage/app/offLine` | `AppDeployCenterImpl:332` → `OffLineAppTask` | ✅ | `task_step_flow` |
| `APP_MIGRATE(11,"应用数据迁移")` | `/data/migrate/init` | `MachineManageController:86` / `InstanceDeployCenterImpl:461` → `MachineSyncTask` | ✅ | `task_step_flow` |
| `APP_IMPORT(12,"应用导入")` | `/import/app/init` | 导入完成后转入 `APP_AUDIT` 流程走部署任务 | ✅（间接） | `task_step_flow` |
| `SCAN_CLEAN(13,"数据分析清理")` | 应用工具页 | `AppToolController:191` → `AppScanCleanKeyTask` | ✅ | `task_step_flow` |
| `REGISTER_USER_APPLY(3,"用户注册")` | `/user/apply` | 审批即生效，无执行体 | ❌ | `app_audit` |

### 扩容的三条具体链路

| 运维动作 | 触发入口 | 执行主体 | 进度 / 状态落点 | 是任务？ |
|---|---|---|---|---|
| 集群水平扩容（加节点 + 迁 slot） | `AppManageController` `/startHorizontalScale`、`/retryHorizontalScale`、`/checkHorizontalScale`、`/showReshardProcess` | `AppDeployCenterImpl.startHorizontal` / `retryHorizontal` → `RedisClusterReshard.migrateSlot`（`AsyncThreadPoolFactory.RESHARD_PROCESS_THREAD_POOL` 异步执行） | `instance_reshard_process` 表 + `ReshardStatusEnum`（RUNNING(0)/FINISH(1)/ERROR(2)） | ❌ |
| 集群加节点（建节点 + `CLUSTER MEET`，不分配 slot） | `AppDeployCenter.addHorizontalNodes` | `RedisDeployCenter.createRunNode` + `RedisClusterReshard.joinCluster` | `instance_info` + `instance_reshard_process` | ❌ |
| 集群扩容（批新机器建节点并组建集群） | `TaskService.addRedisClusterAppTask` → `RedisClusterAppDeployTask` | 任务框架（步骤见「应用部署 / 机器运维」） | `task_step_flow` | ✅ |
| 缩容 / 摘节点 / 下线实例 | `TaskService.addRedisSlaveServerOfflineTask`、`addRedisSentinelListOfflineTask`、`addTwemproxyOfflineTask`、`addRedisSentinelAppOfflineTask` | 指向**仓库中不存在的任务类** → 执行时 `getBeanById` 失败 ⇒ 任务 ABORT | — | ⚠️ 死路径 |
| 整应用下线 | `TaskService.addOffLineAppTask` → `OffLineAppTask` | 任务框架（3 步） | `task_step_flow` | ✅ |

> 注意：水平扩容与垂直扩容都**不会**在 `task_step_flow` 里留下任何步骤记录。
> 想确认一次扩容是否成功，要查 `instance_reshard_process`（水平）或 `instance_info.mem` / `app_audit`（垂直），
> 而不是查任务表。

## 死路径与孤儿类

`TaskService` 里还有一批入口点指向**代码库中不存在的任务类**（Pika / Memcache / Codis / NutCracker 等历史产品线）。
一旦被调用，`executeTask` 里的 `springContextUtil.getBeanById(className)` 会抛异常，任务直接 `ABORT`。
新增任务前请先确认类确实存在。


| 入口点 | 指向的任务类 | 仓库内调用方 | 状态 |
|---|---|---|---|
| `addAppConfigFlushZkTask` | `AppConfigFlushZkTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addCodisDashboardTask` | `CodisDashboardInstallTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addCodisProxyInstallTask` | `CodisProxyInstallTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addCodisServerInstallTask` | `CodisServerInstallTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addMachineSlaveRebuildTask` | `MachineSlaveRebuildTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addMemcacheClusterOfflineTask` | `MemcacheClusterOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addMemcacheStopTask` | `MemcacheStopTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addNutCrackerInstallTask` | `NutCrackerInstallTask` | `com/sohu/cache/task/tasks/TwemproxyAppDeployTask.java` | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addNutCrackerListOfflineTask` | `NutCrackerListOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addNutCrackerScaleOutTask` | `NutCrackerScaleOutTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addNutCrackerStopTask` | `NutCrackerStopTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addPikaInstallTask` | `PikaInstanceInstallTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addPikaSentinelAppOfflineTask` | `PikaSentinelAppOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addPikaSentinelAppTask` | `PikaSentinelInstallTask` | `com/sohu/cache/web/ctrl/AppManageController.java` | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addPikaSlaveOfflineTask` | `PikaSlaveOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addPikaStopTask` | `PikaStopTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisMigrateToolInstallTask` | `RedisMigrateToolInstallTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisPortInstallTask` | `RedisPortInstallTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisSentinelAddTask` | `PikaSlaveOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisSentinelAppOfflineTask` | `RedisSentinelAppOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisSentinelListOfflineTask` | `AppRedisSentinelOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisSentinelStopTask` | `RedisSentinelStopTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisServerFlushDataTask` | `RedisServerFlushDataTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisServerStartTask` | `RedisServerStartTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisServerStopTask` | `RedisServerStopTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRedisSlaveServerOfflineTask` | `RedisSlaveServerOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addRemoveRedisMigrateToolTask` | `RedisMigrateToolRemoveTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addSlavePikaRebuildTask` | `PikaSlaveRebuildTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addSlaveRedisSentinelFailoverTask` | `RedisSentinelFailoverTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addSlaveRedisServerRebuildTask` | `RedisSlaveServerRebuildTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addTwemproxyAppTask` | `TwemproxyAppInstallTask` | `com/sohu/cache/web/ctrl/AppManageController.java` | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addTwemproxyFaultMachineFailoverTask` | `TwemproxyFaultMachineFailoverTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addTwemproxyFlushAllDataTask` | `TwemproxyKeyAnalysisTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addTwemproxyOfflineTask` | `TwemproxyOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addTwemproxyPikaFlushAllDataTask` | `TwemproxyPikaFlushDataTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addTwemproxyPikaOfflineTask` | `TwemproxyPikaOfflineTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addTwemproxyPikaTask` | `TwemproxyPikaInstallTask` | `com/sohu/cache/web/ctrl/AppManageController.java` | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| `addTwemproxyToTwemproxyTask` | `TwemproxyToTwemproxyTask` | **无调用方** | 类不存在 ⇒ 执行时 `getBeanById` 失败 ⇒ 任务 ABORT |
| — | `TwemproxyAppDeployTask` | — | 任务类存在，但 `TaskService` 里没有入口点（只能被父任务内部调用） |

---

## 端到端回归

| 脚本 | 套件 | 覆盖 | 需要的本地环境 |
|---|---|---|---|
| `cachecloud-web/script/e2e_job_catalog.py` | `catalog` | **静态一致性**：步骤顺序、入口点、以及本文件里的断言（死路径 / 孤儿类 / 触发入口 / 父子关系 / 条件步骤）是否与源码一致 | 无（秒级） |
| 同上 | `cloud` | `CloudVmProvisionTask`、`CloudVmReleaseTask` 真实链路：创建虚机 → 真实 SSH 登录 → 登记主机池 → 释放 | 适配器 + docker 厂商 + dev 镜像 |
| 同上 | `redis` | **16 个任务类**：键值分析（父任务 + 5 个实例级分析子任务）、应用诊断（扫描键 / 大 key / 空闲键 / 删除键 / 数据清理 ×3 种模式） | MySQL + web + 一个「单节点集群」Redis 作分析目标 |
| `cachecloud-web/script/cloud-vm-e2e.sh` | — | 云主机开通/释放全链路（bash 版，含真实 SSH 登录、`machine_info` 登记、容器清理） | 同 `cloud` |
| `cloud-provider-adaptor/script/local-loop.sh` | — | 适配器自身（HMAC API）的全特性回归，与本目录无关 | 适配器 |

### 33 个任务类的 e2e 覆盖情况

| 状态 | 任务类 | 说明 |
|---|---|---|
| ✅ 已覆盖（18） | `AppKeyAnalysisTask`、`RedisServerKeyTypeAnalysisTask`、`RedisServerBigKeyAnalysisTask`、`RedisServerKeyTtlAnalysisTask`、`RedisServerIdleKeyAnalysisTask`、`RedisServerKeyValueAnalysisTask`、`AppScanKeyTask`、`InstanceScanKeyTask`、`AppBigKeyTask`、`InstanceBigKeyTask`、`AppIdleKeyTask`、`InstanceIdleKeyTask`、`AppDelKeyTask`、`InstanceDelKeyTask`、`AppScanCleanKeyTask`、`InstanceScanCleanKeyTask`、`CloudVmProvisionTask`、`CloudVmReleaseTask` | 只依赖 Jedis 访问目标 Redis（或适配器 API），不需要 SSH |
| ⚠️ 需要 SSH（7） | `AppHotKeyTask`、`InstanceHotKeyTask`（`executeAdminCommand` → `machineCenter.executeShell`）、`TopologyExamTask`、`MachineExamTask`、`MachineSyncTask`、`RedisServerInstallTask`、`RedisSentinelInstallTask` | dev 虚机（`cpa-dev-vm`）已带 sshd，可作为 SSH 目标；仓库里也已有 `redis-6.2.4-make.tar.gz` 可供安装任务下载 |
| ⚠️ 需要真实集群（2） | `AppSlotAnalysisTask`、`InstanceSlotAnalysisTask` | 用 `CLUSTER COUNTKEYSINSLOT`，单机 Redis 上会失败；需要真集群（≥3 主节点） |
| ⚠️ 需要 SSH + 资源仓库（4） | `RedisClusterAppDeployTask`、`RedisStandaloneAppDeployTask`、`RedisSentinelAppDeployTask`、`TwemproxyAppDeployTask` | 依赖安装包（`system_resource` type=1 → `http://cpa-dev-repo`）、`resource` 表、`app_audit` 审批链 |
| ❌ 需要编译容器（1） | `PackCompileTask` | 在编译容器里编译 Redis 源码，本地开发栈没有这个能力 |
| ❌ 尚未覆盖（1） | `OffLineAppTask` | 需要一个已部署实例的应用（依赖上面那批部署任务先跑通） |

> 分析目标 Redis 必须是 **cluster 模式**：键值分析会执行 `READONLY`，单机模式直接报
> `ERR This instance has cluster support disabled`。而单节点集群必须显式设置
> `cluster-announce-ip`，否则节点认不出自己、`cluster_state` 一直是 `fail`、
> 所有命令返回 `CLUSTERDOWN`。`e2e_job_catalog.py` 的 `start_target_redis()` 已经把这套
> 初始化做好了。

## 边界

- 本目录只覆盖 **CacheCloud 侧的任务框架**（`task_queue` + `BaseTask`）。扩容 / 缩容等**非任务型**运维流程见上一节「非任务型运维流程」。适配器侧的异步操作（`cloud_operation`）有独立的操作引擎与状态机，见适配器设计文档 §3.18。
- Quartz 定时作业（`com.sohu.cache.schedule.jobs.*`，如 `AppDailyJob`、`TaskExecuteJob`）不是任务类型，不在本目录内；它们只是**触发器**。
