# `com.sohu.cache.alert` (cachecloud-custom)

Module: `cachecloud-custom` · interfaces for the two alert delivery channels (email, WeChat) used by CacheCloud.

## Purpose
Defines the contracts through which `cachecloud-web` delivers alert and notification messages. The web module decides when and what to send (instance inspectors, daily reports, app lifecycle notices) and calls these interfaces to do the actual delivery; the transport is deployment-specific and lives behind them. Default implementations are in `com.sohu.cache.alert.impl`.

## Key classes
| Class | Role |
|---|---|
| `EmailComponent` | Email delivery: `sendMail` (two overloads, with and without CC list), `sendDailyMail`, `sendMailToAdmin`, plus `getAdminEmail()` for the admin address list. |
| `WeChatComponent` | WeChat delivery: `sendWeChat`, `sendWeChatToAll`, `sendWeChatToAdmin`. |

Sub-packages: `com.sohu.cache.alert.impl` (defaults), `com.sohu.cache.alert.utils` (`AlertUtils`).

## How it's wired
Registered by `com.sohu.cache.DefaultCustomConfiguration` as `@Bean("emailComponent") @ConditionalOnMissingBean` and `@Bean("weChatComponent") @ConditionalOnMissingBean`. In `cachecloud-web`, `com.sohu.cache.alert.impl.BaseAlertService` injects both with `@Autowired(required = false)` as `protected` fields, so all inspectors extending it (`com.sohu.cache.inspect.impl`: `InstanceRunInspector`, `AppMemInspector`, `AppClientConnInspector`, `AppHitPrecentInspector`, `InstanceStateInspector`) call them without importing the types. Remaining callers inject `EmailComponent` with plain `@Autowired`.

## Dependencies
- Uses: `java.util.List` only.
- Used by (email): the `BaseAlertService` subclasses above, `com.sohu.cache.web.util.AppEmailUtil`, `com.sohu.cache.web.controller.OperationController`, `com.sohu.cache.machine.impl.MachineCenterImpl`, `com.sohu.cache.stats.app.impl.AppDailyDataCenterImpl`, `com.sohu.cache.stats.app.impl.AppPersistenceCheckCenterImpl`, `com.sohu.cache.stats.admin.impl.CoreAppsStatCenterImpl`, `com.sohu.cache.stats.instance.impl.InstanceAlertConfigServiceImpl`, `com.sohu.cache.stats.instance.impl.InstanceDeployCenterImpl`, `com.sohu.cache.web.service.impl.AppAutoCapacityServiceImpl`, `com.sohu.cache.web.service.impl.AppRedisCommandCheckServiceImpl`.
- Used by (WeChat): the `BaseAlertService` subclasses above, `com.sohu.cache.task.util.AppWechatUtil`.

## Notes
- Every method of both interfaces has at least one call site in `cachecloud-web`, including `sendDailyMail` (daily reports in `AppDailyDataCenterImpl` and `CoreAppsStatCenterImpl`, with `ccList` = `null`).
- `getAdminEmail()` is expected to return a comma-separated list: callers do `emailComponent.getAdminEmail().split(ConstUtils.COMMA)` to build CC lists.
- The `boolean` results are ignored everywhere except `NoticeManageController`, which reports the result of `AppEmailUtil.noticeAllUser` (and thus of `sendMail`) as the success flag of the "notice all users" action.
- A same-named package exists in `cachecloud-web` (`com.sohu.cache.alert.InstanceAlertService` plus `bean/`, `impl/`, `strategy/`) holding the alert *strategy* side. Its `BaseAlertService` is the consumer of these interfaces; the two packages are otherwise distinct.
