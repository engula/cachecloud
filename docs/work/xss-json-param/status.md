# Status — xss-json-param

- **ID**：S2
- **状态**：已修复并验证（2026-12-04）
- **分支**：`fix/cpa-review-findings`（未单独开分支：本次工作流的前序产物——任务目录与 e2e——也在该分支上）

## 修复内容

| 文件 | 改动 |
|---|---|
| `cachecloud-web/src/main/java/com/sohu/cache/web/util/JsonParamUtil.java` | 新增：JSON 参数解析（先反转义） |
| `cachecloud-web/src/main/java/com/sohu/cache/web/controller/AppToolController.java` | `params` 改用 `JsonParamUtil.parseMap` |
| `cachecloud-web/src/main/java/com/sohu/cache/web/controller/TaskController.java` | `prettyParamText` 改用 `JsonParamUtil.parseObject` |
| `cachecloud-web/src/test/java/com/sohu/cache/web/util/JsonParamUtilTest.java` | 新增回归测试（4 用例） |
| `cachecloud-web/pom.xml` | surefire includes 增加 `**/web/util/JsonParamUtilTest.java` |

## 验证

| 项 | 命令 | 结果 |
|---|---|---|
| 单元测试 | `mvn -pl cachecloud-web test` | Tests run: 49, Failures: 0, Errors: 0 |
| 端到端 | `python3 cachecloud-web/script/e2e_job_catalog.py` | 4/4 通过（catalog ×2、cloud、redis） |

其中 `redis` 套件里的「数据分析清理」任务在修复前必然 500，修复后三种
`operateType` 模式（0 仅分析 / 1 分析清理 / 2 重置 TTL）全部跑通，步骤集与目录一致。

## 遗留

- `AppToolController` / `TaskController` 之外若再出现「JSON 字符串参数」，同样要套 `JsonParamUtil`；
  建议后续把「参数类型」这件事收敛成统一入口，而不是逐个 controller 自觉调用。
- XSS 过滤器对**所有**参数转义这件事本身值得复核（模板侧已转义），但那是独立议题，本次未动。
