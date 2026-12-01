# `com.sohu.cache.alert.utils` (cachecloud-custom)

Module: `cachecloud-custom` · static holder for alert endpoint URLs and owner contact lists populated from the system configuration.

## Purpose
`AlertUtils` is a class with six `public static` non-final `String` fields and no methods. Three hold alert HTTP endpoint URLs (`EMAIL_ALERT_INTERFACE`, `MOBILE_ALERT_INTERFACE`, `WECHAT_ALERT_INTERFACE`) and three hold owner contact lists (`EMAILS`, `PHONES`, `WECHAT`). `cachecloud-web` fills them at startup from its configuration table; only `EMAILS` is read back.

## Key classes
| Class | Role |
|---|---|
| `AlertUtils` | Static field holder. Field comments: `EMAIL_ALERT_INTERFACE` "邮箱报警接口", `MOBILE_ALERT_INTERFACE` "短信报警接口", `WECHAT_ALERT_INTERFACE` "微信报警接口", `EMAILS` "报警邮箱", `PHONES` "报警电话", `WECHAT` "报警微信". |

## How it's wired
Not a Spring bean and not initialized in this module. `cachecloud-web` populates the fields by direct static assignment in `ConfigServiceImpl` when it loads the system configuration.

## Dependencies
- Uses: nothing.
- Used by: `com.sohu.cache.web.service.impl.ConfigServiceImpl` — assigns all six fields from the config keys `cachecloud.owner.email`, `cachecloud.owner.phone`, `cachecloud.owner.weChat`, `cachecloud.email.alert.interface`, `cachecloud.mobile.alert.interface`, `cachecloud.weChat.alert.interface`; `com.sohu.cache.stats.app.impl.AppDailyDataCenterImpl` and `com.sohu.cache.stats.admin.impl.CoreAppsStatCenterImpl` — read `EMAILS` (split on `","`) as the recipient list for `sendDailyMail`.

## Notes
- `EMAILS` is the only field read anywhere in `cachecloud-web`; the other five are written and never consumed by Java code in the repository. Nothing in this module reads any of them (`DefaultEmailComponent`/`DefaultWeChatComponent` do not reference `AlertUtils`).
- All fields are mutable statics shared JVM-wide; they are `null` until `ConfigServiceImpl` runs.
- There is no `com.sohu.cache.alert.utils` package in `cachecloud-web`.
