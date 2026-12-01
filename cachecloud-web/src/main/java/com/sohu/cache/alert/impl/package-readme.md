# `com.sohu.cache.alert.impl`

Module: `cachecloud-web` · Implementations in the alert tree: the fault-history service and the base class that gives inspectors access to the alert channels.

## Purpose
Two unrelated classes live here. `InstanceAlertServiceImpl` is the only implementation of `com.sohu.cache.alert.InstanceAlertService` (instance fault list for the UI). `BaseAlertService` is the common superclass of every class in `com.sohu.cache.inspect.impl`: it gives them the `EmailComponent`/`WeChatComponent` senders and the `AppAlertRecordService` that persists alert records. Touch this package to change which channels inspectors can reach, not to change alert logic.

## Key classes
| Class | Role |
|---|---|
| `InstanceAlertServiceImpl` | `@Service`. Delegates `getListByInstId` to `InstanceFaultDao` (table `instance_fault`, ordered by `create_time desc`). |
| `BaseAlertService` | Not a bean, not annotated. Holds `logger` and three `@Autowired(required = false)` fields: `emailComponent`, `weChatComponent` (interfaces from `com.sohu.cache.alert` in `cachecloud-custom`) and `appAlertRecordService` (`com.sohu.cache.web.service.AppAlertRecordService`). Contains no logic. |

## How it's wired
- `InstanceAlertServiceImpl`: `@Service`, picked up by the `@SpringBootApplication` component scan; injected into `com.sohu.cache.web.controller.InstanceController`.
- `BaseAlertService`: never instantiated directly. Its subclasses are the inspectors in `com.sohu.cache.inspect.impl` — five are anonymous inner beans in `spring/spring-inspector.xml`, `InstanceStateInspector` is `@Component`. The `@Autowired` fields on XML-defined beans are populated because Spring Boot registers the annotation post-processors for the whole context.

## Dependencies
- Uses: `com.sohu.cache.dao.InstanceFaultDao`; `com.sohu.cache.web.service.AppAlertRecordService` (`saveAlertInfoByType` writes `app_alert_record` asynchronously); `EmailComponent`/`WeChatComponent` from `com.sohu.cache.alert` **in `cachecloud-custom`**.
- Used by: `com.sohu.cache.web.controller.InstanceController` (fault list); all six classes in `com.sohu.cache.inspect.impl` extend `BaseAlertService`.

## Notes
- `required = false` on `appAlertRecordService` means a missing bean would not fail startup; the NPE would only surface the first time an inspector alerts. `emailComponent`/`weChatComponent` are always present via the custom-module defaults.
- The actual `sendMail*`/`sendWeChat*`/`saveAlertInfoByType` calls are all in the subclasses; this class is only a dependency holder.
