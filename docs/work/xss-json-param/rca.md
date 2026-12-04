# RCA — JSON 请求参数被 HTML 转义

## 现象

`AppToolController.submitDiagnostic`（`type=6`）与 `TaskController.changeParam` 里，
以 JSON 字符串形式传入的参数在服务端变成了 HTML 实体形态，fastjson 解析必然失败。

## 根因

`XssFilter`（`FilterRegistrationBean`，urlPatterns = `/*`）通过
`XssHttpServletRequestWrapper` 覆写 `getParameter`，对每个参数值调用
`HtmlUtils.htmlEscape`。该方法把 `"` 转成 `&quot;`、`<` 转成 `&lt;`、`&` 转成 `&amp;`。

JSON 语法本身依赖 `"`，所以**凡是「参数内容是 JSON 字符串」的接口都会被破坏**：

| 接口 | 参数 | 消费方 |
|---|---|---|
| `/manage/app/tool/diagnostic/submit`（type=6） | `params` | `JSONObject.parseObject(params, Map.class)` |
| `/manage/task/changeParam` | `prettyParamText` | `JSONObject.parseObject(prettyParam)` |

前端 `templates/manage/diagnosticTool/diagnosticScanClean.html:145` 正是用
`params: mapToJson(paramMap)` 以 JSON 字符串提交——所以这个功能**从来没能工作过**。

## 为什么不是「转义得不彻底」

转义本身是 XSS 防护的有意行为：模板（Freemarker）会对输出再次转义，
参数侧再转义一次属于**过度转义**。问题不是转义多了一层，而是
**服务端把机器可读的参数当成了要展示给人看的文本**。

## 修复方向选择

| 方案 | 评价 |
|---|---|
| A. 在过滤器里不转义「像 JSON 的参数」 | 靠猜参数内容判断，攻击面反而变大；且过滤器是全局的，改动影响所有接口 |
| B. 在过滤器里按参数名放行 | 白名单式绕过，容易被后来者当成「参数名可信任」，安全语义变差 |
| C. **在消费方先反转义再解析**（采纳） | 反转义是转义的精确逆运算，对未被转义的输入是幂等的；不改动过滤器的全局行为 |

采纳 C。落地为 `com.sohu.cache.web.util.JsonParamUtil`：

- `parseMap(String)` / `parseObject(String)`：先 `HtmlUtils.htmlUnescape`，再交给 fastjson
- 两个消费点（`AppToolController` / `TaskController`）改用它

## 回归测试

`cachecloud-web/src/test/java/com/sohu/cache/web/util/JsonParamUtilTest.java`（4 个用例）：

1. 被 XSS 转义过的 JSON 能解析出正确字段（**核心回归用例**）
2. 未转义的普通 JSON 也能解析
3. JSONObject 形态同样正确
4. 空参数返回空 Map

测试在修复前是编译失败（RED），修复后 4/4 通过（GREEN）。
