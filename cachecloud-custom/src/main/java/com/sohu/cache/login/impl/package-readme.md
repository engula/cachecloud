# `com.sohu.cache.login.impl` (cachecloud-custom)

Module: `cachecloud-custom` · default `LoginComponent` with an optional HTTP password check against the application's own `/manage/loginCheck`.

## Purpose
`DefaultLoginComponent` is the only default in this module with real behaviour. `passportCheck` either calls back into the running CacheCloud instance over HTTP to validate the user name/password pair, or accepts every pair, depending on the static flag `EnvCustomUtil.pwdswitch`. `getRedirectUrl` implements the local, cookie-based login flow (return to the originally requested URL); `getEmail` and `getLogoutUrl` return `null` because no SSO is wired by default.

## Key classes
| Class | Role |
|---|---|
| `DefaultLoginComponent` | Implements `LoginComponent`. Fields: `@Autowired RestTemplate restTemplate`, `@Value("${server.port:8080}") String serverPort`, constant `RELATIVE_URL = "/manage/loginCheck"`. |

## How it's wired
Instantiated with `new` in `com.sohu.cache.DefaultCustomConfiguration` (`@Bean("loginComponent") @ConditionalOnMissingBean`). Because the instance is returned from a `@Bean` method, Spring still resolves its `@Autowired` and `@Value` fields; the `RestTemplate` comes from `com.sohu.cache.configuration.DefaultRestTemplateConfig`.

## Dependencies
- Uses: `com.sohu.cache.login.LoginComponent`; `com.sohu.cache.utils.EnvCustomUtil` (`pwdswitch`); `org.springframework.web.client.RestTemplate`; `commons-lang3` `StringUtils`; SLF4J; `javax.servlet.http.HttpServletRequest`.
- Used by: `com.sohu.cache.DefaultCustomConfiguration` only.

## Notes
- `pwdswitch` is `false` by default and nothing in the repository sets it to `true`; enabling the HTTP check requires changing the `public static` field in source.
- With `pwdswitch == false`, `passportCheck` returns `true` for any credentials (the method carries `//todo need to implement by your own business`); the web module still applies its own `app_user` checks.
- With `pwdswitch == true`, `passportCheck` POSTs a JSON body `{"name": ..., "password": ...}` (a `Map` via `restTemplate.postForObject`) to `http://<host>:<server.port>/manage/loginCheck`, where `<host>` is `InetAddress.getLocalHost().getHostAddress()` or `127.0.0.1` if that lookup fails, and returns `true` only if the JSON response has `status == 200`. The endpoint is `LoginController.loginCheck` (`@RequestBody AppUser`), which compares the submitted password with the stored password of the user with that name.
- `getRedirectUrl` builds `<contextPath>/manage/login?redirectUrl=<requestURI>` and appends `?` plus the URL-encoded query string when the request has one.
- There is no `com.sohu.cache.login.impl` package in `cachecloud-web`.
