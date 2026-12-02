# `com.sohu.cache.task.tasks.cloud`

Module: `cachecloud-web` · 云主机开通与释放的可续跑任务流（基于 `BaseTask` + `task_queue`）。

## 类清单
- `CloudVmProvisionTask` — 6 步任务：`init → submitProvision → waitOperation → checkSsh → registerMachine → showResult`，通过 `paramMap` 持久化 `operationId`、`vmIds`、`registeredIps` 实现断点续跑。
- `CloudVmReleaseTask` — 6 步任务：`init → checkNoInstances → unregisterMachine → deleteVm → waitOperation → showResult`，存在残留实例时强制中止，仅纳管主机（`managed=0`）仅注销主机池不触发云端销毁。
