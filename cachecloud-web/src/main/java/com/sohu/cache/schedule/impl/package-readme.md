# `com.sohu.cache.schedule.impl`

Module: `cachecloud-web` · Implementations of `SchedulerCenter` and `TriggerCenter`: thin wrappers over the clustered Quartz `Scheduler` and `QuartzDao`.

## Purpose
Backs the admin "quartz" page: list triggers (with cron), pause, resume and remove them. Touch this package only to change how trigger state is managed or listed.

## Key classes
| Class | Role |
|---|---|
| `SchedulerCenterImpl` | `@Service("schedulerCenter")`. `pauseTrigger` / `resumeTrigger` / `unscheduleJob` first call `clusterScheduler.checkExists(triggerKey)` and return `false` (logging `triggerKey=... not exists`) when the trigger is gone; `getTrigger` returns the Quartz `Trigger`; listings delegate to `QuartzDao`. |
| `TriggerCenterImpl` | `@Service("triggerCenter")`. Same operations without the existence check (returns `true` unless Quartz throws `SchedulerException`), plus `getTriggersByJobGroup(jobGroup)` and `searchTriggerByNameOrGroup`. No caller injects it. |

## How it's wired
Both are `@Service` beans found by component scan and `@Autowired` with the `clusterScheduler` bean (`SchedulerFactoryBean` in `spring/spring-quartz.xml`, so they only ever see the JDBC-backed scheduler, not `jvmQuartzScheduler`) and `com.sohu.cache.dao.QuartzDao` (MyBatis mapper `QuartzDao.xml`). `SchedulerCenter` is injected by name (`@Resource`) into `com.sohu.cache.web.controller.QuartzManageController`.

## Dependencies
- Uses: Quartz `Scheduler` / `Trigger` / `TriggerKey`; `QuartzDao` queries over `QRTZ_TRIGGERS` left-joined with `QRTZ_CRON_TRIGGERS` (search uses `REGEXP` on trigger name or group); `com.sohu.cache.entity.TriggerInfo`.
- Used by: `com.sohu.cache.web.controller.QuartzManageController` (`SchedulerCenter` only).

## Notes
- Listing goes to the database, not to the in-memory scheduler, so a trigger paused through Quartz shows `PAUSED` on the next page load; `QuartzDao.getTriggersByJobGroup` is only reachable through the unused `TriggerCenter`.
- Exceptions from the DAO are caught and logged and surface as `null` (not an empty list) from `TriggerCenterImpl`.
- Removing a trigger here does not survive a restart: `overwriteExistingJobs=true` re-registers every XML trigger at boot.
