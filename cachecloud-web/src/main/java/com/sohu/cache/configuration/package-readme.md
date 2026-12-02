# `com.sohu.cache.configuration`

Module: `cachecloud-web` · Annotation-based Spring configuration that supplements the XML wiring.

## Purpose
Small `@Configuration` classes, picked up by the `@SpringBootApplication` scan, that define beans easier to express in Java than in `spring-*.xml`: the Hikari datasource consumed by the XML, two executors, the keyed SSH session pool, a Freemarker tweak, MVC path-matching options and one client-report service. Touch this package to add an infrastructure bean or to tune pool sizes.

## Key classes
| Class | Role |
|---|---|
| `DataSourceConfig` | Defines the single application datasource `cacheCloudDB` (`HikariDataSource`), bound to `cachecloud.primary.*`. |
| `SSHPoolConfig` | Defines `clientSessionPool`, a commons-pool2 `GenericKeyedObjectPool<SSHMachineInfo, ClientSession>` built on `SSHSessionPooledObjectFactory` (`com.sohu.cache.ssh`). |
| `AsyncConfiguration` | Defines a `ForkJoinPool` bean with fixed parallelism 256. |
| `AsynExecutorConfiguration` | Defines `asyncExecutor`, a `ThreadPoolTaskExecutor` (core 10, max 50, queue 500, thread prefix `AsyncExecutor-`, `CallerRunsPolicy`); also carries `@EnableAsync`. |
| `AppClientReportBean` | Defines `DealClientReportService` (`DealClientReportServiceImpl`, `initMethod = "init"`, which assembles the client-report async pool). |
| `FreemakerCustomConfig` | Rewrites the auto-configured Freemarker `configuration` bean: template exceptions ignored (`IGNORE_HANDLER`), `useAdaptersForContainers` on. |
| `WebAntPathConfig` | `WebMvcConfigurer` enabling suffix pattern matching and path-extension content negotiation. |
| `CloudAdaptorProperties` / `CloudAdaptorConfig` | Binds `cachecloud.cloud.adaptor.*` and defines `cloudAdaptorRestTemplate` with HMAC-SHA256 `HmacRequestInterceptor` (signing raw path without query string) and non-throwing `ResponseErrorHandler`. |

## How it's wired
All classes are `@Configuration` discovered by component scan; no XML entry references them. Their beans are consumed as follows:
- `cacheCloudDB` is referenced by `ref` in `spring/spring-data.xml` (`jdbcTemplate`, `transactionManager`), `spring/spring-mybatis.xml` (`mysqlSessionFactory`) and `spring/spring-quartz.xml` (`clusterScheduler`).
- `clientSessionPool` is `@Autowired` into `SSHTemplate` (`com.sohu.cache.ssh`).
- `DealClientReportService` is the only client-report service registered by annotation; `clientReportExceptionService`, `clientVersionService`, `appInstanceClientRelationService`, `clientReportInstanceService` and `appClientService` are `<bean>`s in `spring/spring-client-report.xml`.
- The `cachecloud-custom` module has a same-named package `com.sohu.cache.configuration` holding the pluggable default `DefaultRestTemplateConfig` (`restTemplate` bean, `@ConditionalOnMissingBean(name = "restTemplate")`).

## Dependencies
- Uses: `com.sohu.cache.ssh` — pool key and factory; `com.sohu.cache.client.service` — `DealClientReportService`/`Impl`.
- Used by: `com.sohu.cache.dao` (via `mysqlSessionFactory`), Quartz jobs via `clusterScheduler`, `com.sohu.cache.ssh.SSHTemplate`, `com.sohu.cache.machine.impl.MachineCenterImpl` (`ForkJoinPool`), `com.sohu.cache.web.service.impl.AppAutoCapacityServiceImpl` (`@Async("asyncExecutor")`), `com.sohu.cache.client.heartbeat.RedisClientReportDataController` (`DealClientReportService`), Freemarker view resolution.

## Notes
- Datasource keys: `cachecloud.primary.jdbcUrl/username/password/minimumIdle/maximumPoolSize` per profile yml, `driverClassName`, `connectionTimeout`, `idleTimeout`, `validationQuery` in `application.yml`. HikariCP is pinned to 3.3.1 in `cachecloud-web/pom.xml` and the transitive `HikariCP-java7` from Quartz is excluded there. The `@Bean` method is named `quartzDataSource()` but the datasource is shared by MyBatis, JDBC and Quartz.
- SSH pool settings: `maxTotalPerKey=5`, `maxIdlePerKey=1`, `minIdlePerKey=1`, `maxWaitMillis=30000`, `testWhileIdle`/`testOnReturn` on, eviction run every 20 s, JMX off.
- `AsyncConfiguration` is unrelated to `@Async`: its `ForkJoinPool` is only injected into `MachineCenterImpl`; `InstanceStatsCenterImpl` builds its own `new ForkJoinPool(20)`. The only call site naming the executor is `AppAutoCapacityServiceImpl`; `RedisCenterImpl` uses a bare `@Async`.
- `WebAntPathConfig` re-applies two settings that `application.yml` also sets (`spring.mvc.contentnegotiation.favor-path-extension`, `spring.mvc.pathmatch.use-suffix-pattern`).
