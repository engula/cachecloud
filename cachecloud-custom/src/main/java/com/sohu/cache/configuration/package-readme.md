# `com.sohu.cache.configuration` (cachecloud-custom)

Module: `cachecloud-custom` · registers a default `RestTemplate` bean with short timeouts.

## Purpose
`DefaultRestTemplateConfig` makes a single `RestTemplate` available to the application context, backed by `HttpComponentsClientHttpRequestFactory` (Apache HttpClient) with a 4000 ms connect timeout, a 4000 ms connection-request timeout and a 5000 ms read timeout. No other `RestTemplate` bean is defined anywhere in the repository's Java or XML configuration.

## Key classes
| Class | Role |
|---|---|
| `DefaultRestTemplateConfig` | `@Configuration` with one package-private `@Bean` method `restTemplate()`; the bean is named after the method, `restTemplate`. Timeouts are `private static int` constants on the class. |

## How it's wired
Picked up by the `com.sohu.cache` component scan of `cachecloud-web`'s `ApplicationStarter`; there is no `@Import` and `DefaultCustomConfiguration` does not reference it. The method is guarded by `@ConditionalOnMissingBean(name = "restTemplate")` (written before `@Bean`), so a bean explicitly named `restTemplate` defined earlier suppresses it.

## Dependencies
- Uses: `spring-web` (`RestTemplate`, `HttpComponentsClientHttpRequestFactory`) and Spring Boot's condition annotation, both via `spring-boot-starter-web`. At runtime `HttpComponentsClientHttpRequestFactory` needs Apache HttpClient, which this module's pom does not declare; it comes from `cachecloud-web`'s dependency on `org.apache.httpcomponents:httpclient`.
- Used by: `com.sohu.cache.login.impl.DefaultLoginComponent` (this module) — `@Autowired RestTemplate`, used by `passportCheck` to POST to the application's own `/manage/loginCheck`. In `cachecloud-web`, `com.sohu.cache.stats.instance.impl.InstanceDeployCenterImpl` declares an `@Autowired(required = false) RestTemplate restTemplate` field that is never used.

## Notes
- The only real consumer is `DefaultLoginComponent`, so this bean matters only when `EnvCustomUtil.pwdswitch` is `true`.
- A same-named package exists in `cachecloud-web` (`com.sohu.cache.configuration`: `AppClientReportBean`, `AsyncConfiguration`, `AsynExecutorConfiguration`, `DataSourceConfig`, `FreemakerCustomConfig`, `SSHPoolConfig`, `WebAntPathConfig`). None of those classes defines a `RestTemplate`.
