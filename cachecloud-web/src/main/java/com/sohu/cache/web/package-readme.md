# `com.sohu.cache.web`

Module: `cachecloud-web` · Web-layer parent package: controllers, services, enums, value objects, chart models and utilities.

## Purpose
`com.sohu.cache.web` groups everything behind the HTTP UI of CacheCloud: the controllers for the `/manage/**` admin console, `/user/**`, `/server/**`, `/operation/**` and the client-facing JSON endpoints, the application services they call, and the small types (enums, VOs, chart models, helpers) those two layers share. The directory holds no classes of its own; all code is in the sub-packages below. They all sit under the `com.sohu.cache` root scanned by `@SpringBootApplication` on `com.sohu.cache.ApplicationStarter`, so `@Service`/`@Component` classes here are registered without any XML.

## Sub-packages
| Package | Role |
|---|---|
| `com.sohu.cache.web.controller` | 36 files: 35 controllers (33 extend `BaseController`, which injects the shared services as protected fields) plus `BaseController` itself. |
| `com.sohu.cache.web.service` | 16 service interfaces and `WebClientComponent`: users/login cookie, apps and audits, system config, rolling restart/config change, redis config/command checks, resources, forced migration, tools. |
| `com.sohu.cache.web.service.impl` | The 16 `@Service` implementations of those interfaces. |
| `com.sohu.cache.web.vo` | 21 value objects: the `AppDetailVO` read model, config/command-check DTOs, rolling-restart DTOs, `MachineEnv`, `GeneralResponse`, ... |
| `com.sohu.cache.web.enums` | 27 enums for codes persisted in the DB or shared with the task/stats/machine packages, plus the `WebClients` static holder. |
| `com.sohu.cache.web.util` | Static helpers (`DateUtil`, `WebUtil`, `AESCoder`, `Page`, ...) and two `@Component`s (`AppEmailUtil` mail builder, `IpUtil`). |
| `com.sohu.cache.web.chart` | Parent for Highcharts-related models (no classes of its own). |
