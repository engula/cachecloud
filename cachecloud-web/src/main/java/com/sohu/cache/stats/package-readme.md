# `com.sohu.cache.stats`

Module: `cachecloud-web` · Statistics, alerting and operational "centers" grouped by scope: platform admin, application, instance.

## Purpose
A pure grouping package with no classes of its own. It holds the service layer that sits between the DAOs (`com.sohu.cache.dao`) / Redis access (`com.sohu.cache.redis`) and the controllers and Quartz jobs: computing statistics and daily reports, evaluating instance alert thresholds, and performing application/instance lifecycle operations (deploy, import, migrate, start/stop/forget). Every implementation lives in an `impl` sub-package, is an annotation-scanned `@Service`, and is obtained by bean name or by type; nothing under `stats` is wired in XML.

## Sub-packages
| Package | Role |
|---|---|
| `com.sohu.cache.stats.admin` | Platform-wide (admin) reporting: the "core apps" daily summary email. |
| `com.sohu.cache.stats.app` | Application-level statistics (minute/hour/daily), app deployment, import, offline, vertical/horizontal scaling, data migration and persistence-config checks. |
| `com.sohu.cache.stats.instance` | Instance-level statistics (`standard_statistics`, `instance_statistics`), per-minute alert evaluation, and instance start/stop/forget/log operations. |
