# `com.sohu.cache.alert.impl` (cachecloud-custom)

Module: `cachecloud-custom` · default no-op implementations of `EmailComponent` and `WeChatComponent`.

## Purpose
Provides the beans that exist when a deployment has not supplied its own alert transport. Both classes implement every interface method identically: log a warning `"Please implement the <method> logic."` and report success, so the web application starts and runs without a mail or WeChat backend and every alert is silently dropped.

## Key classes
| Class | Role |
|---|---|
| `DefaultEmailComponent` | Implements `EmailComponent`. The four `boolean` methods log a warning and return `true`; `getAdminEmail()` logs a warning and returns `""`. |
| `DefaultWeChatComponent` | Implements `WeChatComponent`. All three methods log a warning and return `true`. |

## How it's wired
Instantiated with `new` in `com.sohu.cache.DefaultCustomConfiguration` under `@Bean("emailComponent") @ConditionalOnMissingBean` and `@Bean("weChatComponent") @ConditionalOnMissingBean`. Neither class carries Spring annotations; the logger is an instance field obtained from `LoggerFactory.getLogger(this.getClass())`, so the warning is logged under the runtime class (also when the class is subclassed).

## Dependencies
- Uses: `com.sohu.cache.alert` — the interfaces implemented; SLF4J for the warnings.
- Used by: `com.sohu.cache.DefaultCustomConfiguration` only. Callers in `cachecloud-web` depend on the interfaces, never on these classes.

## Notes
- No method throws `UnsupportedOperationException`. The in-app wiki (`cachecloud-web` `static/wiki/access/init.md`, section "六") still shows the throwing shape for both classes; that text is stale.
- Because the defaults return `true`, `NoticeManageController` in `cachecloud-web` reports "success" for a notice to all users even though nothing was sent.
- The same package name exists in `cachecloud-web` (`BaseAlertService`, `InstanceAlertServiceImpl`), which is the consumer side. Do not confuse the two.
