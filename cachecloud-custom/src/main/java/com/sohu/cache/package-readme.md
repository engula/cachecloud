# `com.sohu.cache` (cachecloud-custom)

Module: `cachecloud-custom` · registers the platform's four pluggable components (`emailComponent`, `weChatComponent`, `loginComponent`, `reportDataComponent`) with no-op defaults.

## Purpose
This is the root package of the `cachecloud-custom` jar (groupId `com.sohu.tv.custom`), a small module that holds the extension interfaces of the CacheCloud platform and their default implementations. `cachecloud-web` depends on the jar and component-scans `com.sohu.cache` (its `ApplicationStarter` lives in the same package), so every `@Configuration` in this module becomes part of the web application's Spring context. The one class here, `DefaultCustomConfiguration`, registers each default under a fixed bean name only if the deployment has not supplied a bean of that type.

## Key classes
| Class | Role |
|---|---|
| `DefaultCustomConfiguration` | `@Configuration` with four `@Bean("<name>") @ConditionalOnMissingBean` methods returning `DefaultEmailComponent`, `DefaultWeChatComponent`, `DefaultLoginComponent`, `DefaultReportDataComponent`. |

Sub-packages: `com.sohu.cache.alert`, `com.sohu.cache.alert.impl`, `com.sohu.cache.alert.utils`, `com.sohu.cache.configuration`, `com.sohu.cache.login`, `com.sohu.cache.login.impl`, `com.sohu.cache.report`, `com.sohu.cache.report.impl`, `com.sohu.cache.utils`.

## How it's wired
- Each `@Bean` method is annotated `@ConditionalOnMissingBean` (no attribute), i.e. the default is skipped when a bean of the method's return type (`EmailComponent`, `WeChatComponent`, `LoginComponent`, `ReportDataComponent`) is already registered.
- Nothing imports `DefaultCustomConfiguration`; it is found by the `@SpringBootApplication` component scan of `com.sohu.cache.ApplicationStarter` in `cachecloud-web`, which also covers this jar because it shares the `com.sohu.cache` package.
- `cachecloud-web`'s `application.yml` sets `spring.main.allow-bean-definition-overriding: true`, so a bean registered later under the same name also replaces the default.
- `com.sohu.cache.configuration.DefaultRestTemplateConfig` is picked up by the same scan but is independent of this class.

## Dependencies
- Uses: `com.sohu.cache.alert`, `com.sohu.cache.login`, `com.sohu.cache.report` and their `impl` sub-packages — the interfaces and defaults it registers.
- Used by: no Java class references `DefaultCustomConfiguration`; the beans it defines are injected by the `cachecloud-web` classes listed in the sub-package READMEs.

## Notes
- Fixed bean names: `emailComponent`, `weChatComponent`, `loginComponent`, `reportDataComponent`.
- Two ways to supply your own implementation, both supported by the code:
  1. Edit the `Default*Component` classes in this module directly (the approach documented in the in-app wiki, `cachecloud-web` `static/wiki/access/init.md`, section "六、系统扩展性模块说明"). Each is a plain class implementing its interface; `DefaultLoginComponent` already contains the `//todo need to implement by your own business` marker.
  2. Define a bean of the interface type in the web application context, named as above. `@ConditionalOnMissingBean` then skips the default; if both get registered, `allow-bean-definition-overriding` lets the later definition win.
- Method signatures an implementation must provide:
  - `LoginComponent`: `boolean passportCheck(String userName, String password)`, `String getEmail(String ticket)`, `String getRedirectUrl(HttpServletRequest request)`, `String getLogoutUrl()`.
  - `EmailComponent`: `boolean sendMail(String title, String content, List<String> emailList, List<String> ccList)`, `boolean sendDailyMail(String title, String content, List<String> emailList, List<String> ccList)`, `boolean sendMail(String title, String content, List<String> emailList)`, `boolean sendMailToAdmin(String title, String content)`, `String getAdminEmail()`.
  - `WeChatComponent`: `boolean sendWeChat(String title, String message, List<String> weChatList)`, `boolean sendWeChatToAll(String title, String message, List<String> weChatList)`, `boolean sendWeChatToAdmin(String title, String message)`.
  - `ReportDataComponent`: six `void report*(Object msg)` methods — `reportCommandData`, `reportExceptionData`, `reportRedisInfoData`, `reportSlowLogData`, `reportLatencyData`, `reportMachineData`.
- None of the defaults throws `UnsupportedOperationException`: `DefaultEmailComponent` and `DefaultWeChatComponent` log a warning and return `true` (`getAdminEmail()` returns `""`), `DefaultReportDataComponent` is empty, and `DefaultLoginComponent` has a working password-check path. The wiki snippets still show `throw new UnsupportedOperationException()`; that text is stale.
- The same package name exists in `cachecloud-web` (`com.sohu.cache.ApplicationStarter` plus the application's sub-packages). This README covers only the `cachecloud-custom` part.
- This module has no tests and no resources; its pom depends on `spring-boot-starter-web` and `commons-lang3` only.
