# `com.sohu.cache.task.util`

Module: `cachecloud-web` · Two helpers used by the task engine: bean lookup by name and WeChat notifications.

## Purpose
`SpringContextUtil` is how `TaskServiceImpl` turns the `task_queue.class_name` string into a task bean; `AppWechatUtil` sends the WeChat alerts that tasks and services emit (aborted step, app audit results, cluster claims, migration events, unknown instances). Touch it to change notification recipients or text, or the bean-resolution strategy.

## Key classes
| Class | Role |
|---|---|
| `SpringContextUtil` | `@Component` implementing `ApplicationContextAware`; `getBeanById(name)` (= `applicationContext.getBean(name)`, used by `TaskServiceImpl.executeTask`), `getBeanByClass`, `getApplicationContext()`. |
| `AppWechatUtil` | `@Component`. Every method returns immediately when `EnvUtil.isDev(environment)` (`local`/`test` profiles) and swallows exceptions. `noticeTaskAbort(taskId, stepName)`, `noticeRmtSyncFinish`, `noticeAppScaleStop`, `noticeRmtUseMaster` and `noticeWildInstance` send to admins (`weChatComponent.sendWeChatToAdmin`, title `ConstUtils.NOTICE_TITLE`); `noticeAppResult(appDesc, appAudit)` and `noticeAppClaim(appDesc, user)` send to the app owner and applicant (`sendWeChat`). Message texts are Chinese, e.g. "任务id=%s,stepName=%s中断，请查看". `WeChatComponent` is `@Autowired(required = false)`. |

## How it's wired
Both are singletons found by component scan. `BaseTask` autowires `AppWechatUtil` for all tasks; `TaskServiceImpl` calls `noticeTaskAbort` whenever a step aborts or throws. `MachineRoomDao`, `AppStatsCenter` and `UserService` are injected in `AppWechatUtil`, but the machine-room lookups are commented out.

## Dependencies
- Uses: `com.sohu.cache.alert.WeChatComponent` (interface in the `cachecloud-custom` module), `com.sohu.cache.dao.MachineRoomDao`, `com.sohu.cache.entity` (`AppAudit`, `AppDesc`, `AppUser`), `com.sohu.cache.stats.app.AppStatsCenter`, `com.sohu.cache.util.ConstUtils`/`EnvUtil`, `com.sohu.cache.web.service` (`AppService`, `UserService`), Spring `ApplicationContextAware`.
- Used by: `com.sohu.cache.task.BaseTask`, `com.sohu.cache.task.impl.TaskServiceImpl`, `com.sohu.cache.task.tasks.*`, `com.sohu.cache.web.service.impl.InstancePortServiceImpl` (`noticeWildInstance`).

## Notes
- `WeChatComponent` is the pluggable extension point of `cachecloud-custom`. Its default implementation, `com.sohu.cache.alert.impl.DefaultWeChatComponent`, does not throw: each method logs "Please implement the sendWeChat logic." and returns `true`, so on a default build every notification is a no-op.
- Callers that exist: `noticeTaskAbort` (the engine) and `noticeWildInstance` (`InstancePortServiceImpl`). `noticeAppResult`, `noticeAppClaim`, `noticeRmtSyncFinish`, `noticeAppScaleStop` and `noticeRmtUseMaster` have no callers in `cachecloud-web` (the `noticeAuditFinish` call in `AppKeyAnalysisTask` is commented out, and that method does not exist).
- `noticeAppResult` looks users up by `appDesc.getUserId()`/`appAudit.getUserId()` but puts `appUser.getName()` (the login name) into the recipient set.
