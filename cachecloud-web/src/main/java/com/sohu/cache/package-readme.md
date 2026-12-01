# `com.sohu.cache`

Module: `cachecloud-web` · Root package: Spring Boot entry point that pulls in the XML-wired application context.

## Purpose
Holds the single `main` class that boots CacheCloud. Everything under `com.sohu.cache` — in this module and in the `cachecloud-custom` jar, which shares the base package — is picked up by the component scan started here, while the wiring that is not annotation-based (services, Quartz, MyBatis, MVC interceptors, inspectors) is loaded from `spring/spring.xml` and its imports. Touch this package only to change how the application boots: what is auto-configured, which XML is imported, which profile is active.

## Key classes
| Class | Role |
|---|---|
| `ApplicationStarter` | `@SpringBootApplication` entry point. Excludes `MybatisAutoConfiguration` (MyBatis is wired by `spring/spring-mybatis.xml` instead), imports XML via `@ImportResource("${spring.application.import}")`, enables `@Async`. `main` runs it with the banner written to the log. |

## How it's wired
- Component scan on `com.sohu.cache` covers both this module and the `cachecloud-custom` jar (same package). The custom module has a same-named `com.sohu.cache` package holding the pluggable defaults: `DefaultCustomConfiguration` (`emailComponent`, `weChatComponent`, `loginComponent`, `reportDataComponent`, each `@ConditionalOnMissingBean`) plus sub-packages `alert`, `login`, `report`, `utils`.
- `spring.application.import` is `classpath:spring/spring.xml` in every `application-{local,test,online,open}.yml`; `spring.xml` imports `spring-quartz.xml`, `spring-mybatis.xml`, `spring-data.xml`, `spring-mvc.xml`, `spring-client-report.xml`, `spring-inspector.xml`.
- `spring.profiles.active: local` and `spring.main.allow-bean-definition-overriding: true` come from `application.yml`.

## Sub-packages
| Package | Role |
|---|---|
| `com.sohu.cache.alert` | Instance alert rules/strategies (`InstanceAlertService`, `strategy/`, `bean/`, `impl/`) |
| `com.sohu.cache.async` | Keyed async execution on named thread pools (`AsyncService`, `AsyncThreadPoolFactory`, `KeyCallable`) |
| `com.sohu.cache.client` | Client report model, ingestion endpoints (`heartbeat/`, component-scanned by `spring-mvc.xml`) and command statistics |
| `com.sohu.cache.configuration` | Java `@Configuration` beans: datasource, executors, SSH pool, Freemarker, MVC, client-report |
| `com.sohu.cache.constant` | Enums and constants (app/instance status, user types, error messages, symbols) |
| `com.sohu.cache.dao` | MyBatis mapper interfaces, scanned by `MapperScannerConfigurer` in `spring-mybatis.xml` |
| `com.sohu.cache.entity` | Domain entities, registered as MyBatis type aliases |
| `com.sohu.cache.exception` | `SSHException`, `IllegalParamException` |
| `com.sohu.cache.filter` | Servlet filters (only `filter.security`: the XSS filter) |
| `com.sohu.cache.inspect` | Host and application inspectors (`Inspector`, `InspectHandler`, `InspectorJob`) |
| `com.sohu.cache.interceptor` | MVC login/authorization interceptors registered in `spring-mvc.xml` |
| `com.sohu.cache.log` | Logback appender that stores task-flow logs in Redis |
| `com.sohu.cache.machine` | Machine management (`MachineCenter`, `MachineDeployCenter`, `PortGenerator`) |
| `com.sohu.cache.protocol` | On-host directory layout and Redis/nutcracker start command builders |
| `com.sohu.cache.redis` | Redis access, deployment and config templating (`RedisCenter`, `RedisDeployCenter`, `AssistRedisService`) |
| `com.sohu.cache.schedule` | Quartz scheduling (`SchedulerCenter`, `TriggerCenter`, `jobs/`) |
| `com.sohu.cache.server` | Host (non-Redis) status collection (`ServerStatusCollector`, `nmon/`, `data/`) |
| `com.sohu.cache.ssh` | Remote shell execution over Apache MINA sshd |
| `com.sohu.cache.stats` | Statistics for admin, app and instance |
| `com.sohu.cache.swagger` | springfox configuration (off unless a property is set) |
| `com.sohu.cache.task` | Task flows (`BaseTask`, `TaskService`, `tasks/`, `entity/`) |
| `com.sohu.cache.util` | Static utilities and `ConstUtils` (mutable global settings) |
| `com.sohu.cache.web` | MVC layer: `controller/`, `service/`, `vo/`, `chart/`, `enums/`, `util/` |

## Dependencies
- Uses: `org.springframework.boot` (auto-configuration, `@ImportResource`); `org.mybatis.spring.boot.autoconfigure` only to name the excluded auto-configuration.
- Used by: the war entry point (`cachecloud-web/target/cachecloud-web.war`).

## Notes
- `ServletComponentScan` is imported but never applied: no `@WebFilter`/`@WebServlet` scanning happens. The one servlet filter is registered via `FilterRegistrationBean` in `com.sohu.cache.filter.security`.
- `@EnableAsync` is declared here and again on `AsynExecutorConfiguration` in `com.sohu.cache.configuration`.
- `app.setAdditionalProfiles()` is called with no arguments, so it adds no profile; the active profile comes from the yml files only.
