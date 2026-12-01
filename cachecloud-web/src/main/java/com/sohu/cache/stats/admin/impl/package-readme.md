# `com.sohu.cache.stats.admin.impl`

Module: `cachecloud-web` · Implementation of the admin daily report service.

## Purpose
Contains `CoreAppsStatCenterImpl`, which renders the platform-wide "core apps" daily email (`【CacheCloud】<date>应用日报`) from a Freemarker template and sends it to administrators. `ExpAppsDailyJob` triggers it once a day; `AppToolController` can trigger it for an arbitrary date.

## Key classes
| Class | Role |
|---|---|
| `CoreAppsStatCenterImpl` | Collects online non-test apps, per-app client gather statistics for the report date and the abnormal host/container list from the previous day, renders `expAppsDaily.ftl` and mails the admins. Wraps everything in a try/catch and returns `false` on error. |

## How it's wired
`@Service("coreAppsStatCenter")` + Lombok `@Slf4j`. All collaborators are `@Autowired` fields: `AppService`, `AppDao`, `UserService`, `ResourceDao`, `EmailComponent` (pluggable, from `cachecloud-custom`), Freemarker `Configuration`, `MachineCenter`.

## Dependencies
- Uses: `AppDao.getOnlineAppsNonTest()` (`app_desc`); `ResourceDao.getResourceById` (Redis version name per app); `UserService.getOfficerName`; `AppService.getFilterAppClientStatGather(-1, searchDate)` (`app_client_statistic_gather` by `gather_time`; the appId argument is ignored); `MachineCenter.getExceptionMachineEnv(now - 1 day)`; `com.sohu.cache.web.util.FreemakerUtils` with template `expAppsDaily.ftl`; `EmailComponent.sendDailyMail`.
- Used by: `com.sohu.cache.schedule.jobs.ExpAppsDailyJob`, `com.sohu.cache.web.controller.AppToolController`.

## Notes
- Recipients are `AlertUtils.EMAILS.split(",")` (admin addresses); CC list is `null`.
- `searchDate` only selects the client-statistics day. The abnormal-machine lookup always uses `now - 1 day`, regardless of `searchDate`.
- `noticeExpAppsDaily(...)` is public but is only called from `sendExpAppsStatDataEmail`.
