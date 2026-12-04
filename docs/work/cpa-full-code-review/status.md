# Status — cpa-full-code-review

**Slug:** `cpa-full-code-review` · **Type:** review + 修复 · **Date:** 2026-12-03
**Target:** `cloud-provider-adaptor/` 全模块（`main` @ `f03026a`） · **Branch:** `fix/cpa-review-findings`
**Artifacts:** [`code-review-01.md`](code-review-01.md) · [`impl-report-01.md`](impl-report-01.md) · [`verification-log.md`](verification-log.md)

## 阶段

| 阶段 | 状态 | 产出 |
|---|---|---|
| 全量通读（按包分组） | ✅ | `code-review-01.md` §2–§8（9 High / 32 Medium / 46 Low） |
| Round 1 修复（9 个并行 worktree 分组） | ✅ | `impl-report-01.md` §1–§2 |
| 设计文档同步（宪法 A1） | ✅ | 设计文档 §3.3/§3.7/§3.8/§3.10/§10/§11/**新增 §15**；plan 价格表格式；`AGENTS.md` 第 6 条 |
| Agent 2 复审（含安全清单） | ✅ | 结论：安全清单 ✅ 通过；提出 3 medium + 6 low + 1 pre-existing |
| Round 2 修复（复审问题） | ✅ | M1 幂等键重试 500/孤儿行、M2 `update_time` 不推进、M3 launch-settings 目标 VPC、L1 `rootDeviceName` 未透传、L2 删除失败滞留 `Deleting`、L4 裸 `token` 未脱敏、L5 脱敏正则 O(N²)、L6 compose 注释与地址、B1 批量长轮询不 404 |
| 回归验证 | ✅ | 适配器 435 测试全绿；cachecloud-web 45 测试全绿；全 reactor `BUILD SUCCESS`；见 `verification-log.md` |
| 人工验证 | ✅ | 开发虚机基础镜像（对齐 cloud-redis-manager）双发行版构建 + 密码/公钥两种模式真实 SSH 登录；`sql/1.1.sql` 库名限定；`update_time` MySQL 实测；systemd `verify` |
| 未验证项（需真实云账号） | ⬜ | Aliyun `DeleteWithDisks=false`、GCP `autoDelete=false`、AWS 保留 EBS、GCP 服务端 filter、AWS AMI 根卷 —— 已在各 provider `package-readme.md` 标注 |

## 结论

- 审查发现的 **9 High / 32 Medium / 46 Low** 全部处理完毕（其中 5 条按既定设计保留，理由见 `impl-report-01.md` §4）。
- 适配器套件 **230 → 435** 测试，全部通过；`cachecloud-web` 43 → 45，全部通过。
- 分支 `fix/cpa-review-findings` 已包含全部提交，**未推送**（等人工确认合并方式）。

## 未合并 / 待人工决策

- 分支尚未合并到 `main`（宪法：不在 `main` 上提交；合并方式由维护者决定：merge / PR / 保留分支）。
- `sql/1.2.sql` 未创建：AWS/GCP 保留磁盘目前只在操作 JSON 中留痕，未在 `cloud_vm` 上落列（后续项）。

## Follow-ups（已发现，未做）

1. `cloud_operation` 增加 `(credential_id, region_id, action)` 索引（配合创建复用查询）。
2. `vm/VmService.hasUpdatableField` 的字段清单应与 mapper 的可更新列保持同步（当前两条路径一致，但易随改动漂移）。
3. `operation/OperationPoller.syncVmFromProvider` 直接调用 `updateSelective`，缺空补丁守卫（当前语句合法，仅刷新时间戳）。
4. `docker/dev-vm` 支持 cloud-init user-data 与磁盘配额（解除 P16 剩余限制）。
5. cachecloud-web 侧可选发送 `idempotencyKey`（当前不发送，行为不变）。
6. 真实账号冒烟：Aliyun 保留磁盘、GCP 保留磁盘、AWS 保留 EBS、GCP 服务端 filter、AWS AMI 根卷绑定。
