# Status — web-cpa-e2e

**Slug:** `web-cpa-e2e` · **Type:** feature（端到端回归脚本） · **Date:** 2026-12-03
**产出:** `cachecloud-web/script/cloud-vm-e2e.sh` · **关联:** 集成设计 §12.1、`docs/work/cpa-full-code-review/`（本脚本发现并修复了该批修复引入的时区缺陷）

## 目标

把集成设计 §12.1 的**手工清单**变成**可重复执行**的回归：走 cachecloud-web 的管理员 JSON 接口
（`/manage/cloudVm/*`）+ 任务框架（`task_queue` / `task_step_flow`），而不是只打适配器自己的 HMAC API
（那是 `cloud-provider-adaptor/script/local-loop.sh` 的职责）。

## 覆盖范围

| 步骤 | 内容 |
|---|---|
| 1 | 前置检查：docker、dev 栈、镜像、jar/war、端口空闲 |
| 2 | 启动适配器（local profile，docker 厂商；静态 IP 池按 devnet 实际网段推导） |
| 3 | 启动 cachecloud-web（local profile） |
| 4 | 校正 `system_resource(type=1)` 指向 dev redis 二进制仓库 |
| 5 | 接口自检：providers / credentials(local-docker) / regions(local) |
| 6 | `POST /manage/cloudVm/provision` → taskId → `GET /manage/task/execute` → 轮询 `task_step_flow` |
| 7 | 断言：`cloud_vm` RUNNING、容器持有静态 IP、`machine_info` 登记（含 `extra_desc` 的 vmId）、机房 `docker-devnet-1`、**真实 SSH 登录** |
| 8 | `POST /manage/cloudVm/release` → taskId → execute → 断言容器删除、`cloud_vm` TERMINATED |

## 运行结果

```
run A exit=0（18 项断言全绿）
run B exit=0（18 项断言全绿，连续两次可重复）
```

## 脚本发现并修复的缺陷

| 缺陷 | 根因 | 修复 |
|---|---|---|
| 云主机开通操作**秒级被判超时**（`TIMEOUT`） | JDBC `serverTimezone=Asia/Shanghai` 与 MySQL 服务器时区（dev 栈 UTC）不一致 ⇒ 服务器生成的 `create_time` 回读时被平移 8 小时 | 超时/回收/幂等窗口改为**数据库侧计算**（`NOW() - INTERVAL`、`TIMESTAMPDIFF`）；dev 栈 MySQL 显式设为 `Asia/Shanghai` |
| `task_step_flow.status` 语义误读 | `sql/3.3.sql` 的注释是旧的（0未开始/1成功/4失败），代码枚举是 `READY(0)/RUNNING(1)/ABORT(2)/SUCCESS(4)/SKIP(5)` | 脚本按代码枚举判定；schema 注释待修（见 follow-ups） |

## Follow-ups

1. `cachecloud-web/sql/3.3.sql` 的 `task_step_flow.status` 注释与 `TaskStepFlowEnum` 不一致，建议修正注释（不改列定义）。
2. `docker/repo/redis/redis-6.2.4-make.tar.gz` 在 `.gitignore` 内，新环境需先跑 `bash cloud-provider-adaptor/docker/build-redis-pkg.sh 6.2.4`（本脚本只校验到「仓库指向」，未安装 Redis 二进制）。
3. 脚本目前覆盖单机单虚机；`zonePlan` 主从亲和（设计 §12.1 第 10 步）尚未脚本化。
