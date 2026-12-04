# Bug Report — 以 JSON 形式传入的请求参数被 XssFilter 转义，接口 500

- **ID**：S2（功能性缺陷：两个接口 100% 失败）
- **发现方式**：为 `docs/design/job-catalog.md` 补「Redis 数据面任务」的端到端回归时，驱动
  「数据分析清理」任务失败
- **首次发现**：2026-12-04，commit `b80f673`（`fix/cpa-review-findings`）
- **影响面**：
  - `POST /manage/app/tool/diagnostic/submit`（`type=6` 数据分析清理）——**整个功能不可用**
  - `GET /manage/task/changeParam`（任务参数编辑）——**整个功能不可用**

## 症状

```
com.alibaba.fastjson.JSONException: illegal identifier : pos 1, line 1, column 2{&quot;operateType&quot;: &quot;0&quot;, ...}
```

HTTP 500。

## 预期 vs 实际

| | 预期 | 实际 |
|---|---|---|
| 服务端收到的 `params` | `{"operateType":"0","pattern":"e2e:scan:*"}` | `{&quot;operateType&quot;: &quot;0&quot;, ...}` |
| 结果 | 解析成功，创建任务 | fastjson 抛 `JSONException`，接口 500 |

## 环境

- 本地开发栈：`local` profile，MySQL `cpa-dev-mysql`（3307）、web `127.0.0.1:8080`
- 复现脚本：`python3 cachecloud-web/script/e2e_job_catalog.py --suite redis`
- 复现次数：≥ 2（修复前每次都失败）

## 证据

`cachecloud-web/src/main/java/com/sohu/cache/filter/security/XssHttpServletRequestWrapper.java`
对**所有**请求参数做 HTML 转义：

```java
@Override
public String getParameter(String name) {
    String value = super.getParameter(name);
    if (value != null) {
        return HtmlUtils.htmlEscape(value);   // " -> &quot;
    }
    return null;
}
```

过滤器注册在 `/*`（`XssFilterConfig`），因此**每个**接口的每个参数都被转义。
