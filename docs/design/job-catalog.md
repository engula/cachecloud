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

## 非任务型运维流程（不在 `task_queue` 内）

有一批运维动作**不是任务类型**：它们不产生 `task_queue` 记录、不产生 `task_step_flow` 步骤，
而是由 Web 请求直接触发、或跑在独立线程池里，进度落在各自的业务表上。
所以「扩容 / 缩容」在上面的任务清单里**找不到对应任务**——这属于设计如此，不是遗漏。
排查扩容/缩容问题时必须知道它们的存在，否则会得出「什么都没发生」的错误结论。

| 运维动作 | 触发入口 | 执行主体 | 进度 / 状态落点 | 是任务？ |
|---|---|---|---|---|
| 集群水平扩容（加节点 + 迁 slot） | `AppManageController` `/startHorizontalScale`、`/retryHorizontalScale`、`/checkHorizontalScale`、`/showReshardProcess` | `AppDeployCenterImpl.startHorizontal` / `retryHorizontal` → `RedisClusterReshard.migrateSlot`（`AsyncThreadPoolFactory.RESHARD_PROCESS_THREAD_POOL` 异步执行） | `instance_reshard_process` 表 + `ReshardStatusEnum`（RUNNING(0)/FINISH(1)/ERROR(2)） | ❌ |
| 集群加节点（建节点 + `CLUSTER MEET`，不分配 slot） | `AppDeployCenter.addHorizontalNodes` | `RedisDeployCenter.createRunNode` + `RedisClusterReshard.joinCluster` | `instance_info` + `instance_reshard_process` | ❌ |
| 集群垂直扩容（改 maxmemory） | `app_audit` 类型 `APP_SCALE(1,"集群容量变更")` → `AppDeployCenter.verticalExpansion` | 直接 `CONFIG SET maxmemory` + `CONFIG REWRITE`（`RedisDeployCenterImpl.modifyInstanceConfig`，见 `redis/impl/RedisDeployCenterImpl.java:904`），再回写 `instance_info.mem` | `app_audit` + `instance_info` | ❌ |
| 集群扩容（批新机器建节点并组建集群） | `TaskService.addRedisClusterAppTask` → `RedisClusterAppDeployTask` | 任务框架（步骤见「应用部署 / 机器运维」） | `task_step_flow` | ✅ |
| 缩容 / 摘节点 / 下线实例 | `TaskService.addRedisSlaveServerOfflineTask`、`addRedisSentinelListOfflineTask`、`addTwemproxyOfflineTask`、`addRedisSentinelAppOfflineTask` | 指向**仓库中不存在的任务类** → 执行时 `getBeanById` 失败 ⇒ 任务 ABORT | — | ⚠️ 死路径 |
| 整应用下线 | `TaskService.addOffLineAppTask` → `OffLineAppTask` | 任务框架（3 步） | `task_step_flow` | ✅ |

> 注意：水平扩容与垂直扩容都**不会**在 `task_step_flow` 里留下任何步骤记录。
> 想确认一次扩容是否成功，要查 `instance_reshard_process`（水平）或 `instance_info.mem` / `app_audit`（垂直），
> 而不是查任务表。

---

## 死路径与孤儿类

`TaskService` 里还有一批入口点指向**代码库中不存在的任务类**（Pika / Memcache / Codis / NutCracker 等历史产品线）。
一旦被调用，`executeTask` 里的 `springContextUtil.getBeanById(className)` 会抛异常，任务直接 `ABORT`。
新增任务前请先确认类确实存在。


| 入口点 | 指向的任务类 | 状态 |
|---|---|---|
| `addAppConfigFlushZkTask` | `AppConfigFlushZkTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisSentinelListOfflineTask` | `AppRedisSentinelOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addCodisDashboardTask` | `CodisDashboardInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addCodisProxyInstallTask` | `CodisProxyInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addCodisServerInstallTask` | `CodisServerInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addMachineSlaveRebuildTask` | `MachineSlaveRebuildTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addMemcacheClusterOfflineTask` | `MemcacheClusterOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addMemcacheStopTask` | `MemcacheStopTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addNutCrackerInstallTask` | `NutCrackerInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addNutCrackerListOfflineTask` | `NutCrackerListOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addNutCrackerScaleOutTask` | `NutCrackerScaleOutTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addNutCrackerStopTask` | `NutCrackerStopTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addPikaInstallTask` | `PikaInstanceInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addPikaSentinelAppOfflineTask` | `PikaSentinelAppOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addPikaSentinelAppTask` | `PikaSentinelInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addPikaSlaveOfflineTask` | `PikaSlaveOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisSentinelAddTask` | `PikaSlaveOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addSlavePikaRebuildTask` | `PikaSlaveRebuildTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addPikaStopTask` | `PikaStopTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisMigrateToolInstallTask` | `RedisMigrateToolInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRemoveRedisMigrateToolTask` | `RedisMigrateToolRemoveTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisPortInstallTask` | `RedisPortInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisSentinelAppOfflineTask` | `RedisSentinelAppOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addSlaveRedisSentinelFailoverTask` | `RedisSentinelFailoverTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisSentinelStopTask` | `RedisSentinelStopTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisServerFlushDataTask` | `RedisServerFlushDataTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisServerStartTask` | `RedisServerStartTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisServerStopTask` | `RedisServerStopTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addRedisSlaveServerOfflineTask` | `RedisSlaveServerOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addSlaveRedisServerRebuildTask` | `RedisSlaveServerRebuildTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addTwemproxyAppTask` | `TwemproxyAppInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addTwemproxyFaultMachineFailoverTask` | `TwemproxyFaultMachineFailoverTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addTwemproxyFlushAllDataTask` | `TwemproxyKeyAnalysisTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addTwemproxyOfflineTask` | `TwemproxyOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addTwemproxyPikaFlushAllDataTask` | `TwemproxyPikaFlushDataTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addTwemproxyPikaTask` | `TwemproxyPikaInstallTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addTwemproxyPikaOfflineTask` | `TwemproxyPikaOfflineTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| `addTwemproxyToTwemproxyTask` | `TwemproxyToTwemproxyTask` | 类不存在（执行时 `getBeanById` 失败 ⇒ 任务 ABORT） |
| — | `PackCompileTask` | 任务类存在但 `TaskService` 里没有入口点 |
| — | `TwemproxyAppDeployTask` | 任务类存在但 `TaskService` 里没有入口点 |

---

## 端到端回归

| 脚本 | 覆盖 |
|---|---|
| `cachecloud-web/script/e2e_job_catalog.py` | **目录一致性**：逐个任务类比对本文件与源码的步骤顺序与入口点（静态，无需运行环境）；并驱动云主机任务（`CloudVmProvisionTask` / `CloudVmReleaseTask`）跑通真实链路，逐个断言目录里登记的步骤都出现在 `task_step_flow` 且为 `SUCCESS(4)` |
| `cachecloud-web/script/cloud-vm-e2e.sh` | 云主机开通/释放全链路（含真实 SSH 登录、`machine_info` 登记、容器清理） |
| `cloud-provider-adaptor/script/local-loop.sh` | 适配器自身（HMAC API）的全特性回归，与本目录无关 |

---

## 边界

- 本目录只覆盖 **CacheCloud 侧的任务框架**（`task_queue` + `BaseTask`）。扩容 / 缩容等**非任务型**运维流程见上一节「非任务型运维流程」。适配器侧的异步操作（`cloud_operation`）有独立的操作引擎与状态机，见适配器设计文档 §3.18。
- Quartz 定时作业（`com.sohu.cache.schedule.jobs.*`，如 `AppDailyJob`、`TaskExecuteJob`）不是任务类型，不在本目录内；它们只是**触发器**。
