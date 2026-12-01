# `com.sohu.cache.stats.admin`

Module: `cachecloud-web` · Platform-wide (admin) statistics reporting.

## Purpose
Holds the admin-scope statistics service: it assembles a platform-wide daily report ("应用日报") covering all online non-test applications and emails it to the administrator list. It is distinct from the per-application daily report in `com.sohu.cache.stats.app`. Touch this package when you need to change what the platform-wide daily summary contains or who receives it.

## Key classes
| Class | Role |
|---|---|
| `CoreAppsStatCenter` | Interface with one method, `sendExpAppsStatDataEmail(String searchDate)`: build and send the admin daily report for a date (`yyyy-MM-dd`; blank means yesterday). Returns `false` instead of throwing on failure. |

## How it's wired
Nothing is registered in this package. The only implementation, `CoreAppsStatCenterImpl` in `com.sohu.cache.stats.admin.impl`, is an annotation-scanned `@Service("coreAppsStatCenter")`; callers look it up by that bean name or inject it by type.

## Dependencies
- Implementations: `com.sohu.cache.stats.admin.impl`
- Used by: `com.sohu.cache.schedule.jobs.ExpAppsDailyJob` (bean-name lookup, passes `null` for "yesterday"), `com.sohu.cache.web.controller.AppToolController` (manual trigger with a chosen date).
