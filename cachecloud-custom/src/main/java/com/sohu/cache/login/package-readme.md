# `com.sohu.cache.login` (cachecloud-custom)

Module: `cachecloud-custom` · interface for delegating user login to a deployment's own authentication system.

## Purpose
`LoginComponent` is the hook through which `cachecloud-web` verifies credentials of non-super-administrator users and, for SSO-style setups, resolves a user from a ticket and computes login/logout redirect URLs. The super administrator (configured via `cachecloud.admin.user.name`/`cachecloud.admin.user.password`, default `admin`/`admin`) never goes through it. The default implementation is in `com.sohu.cache.login.impl`.

## Key classes
| Class | Role |
|---|---|
| `LoginComponent` | `passportCheck(String userName, String password)` — credential check; `getEmail(String ticket)` — ticket to email; `getRedirectUrl(HttpServletRequest request)` — login-page URL carrying the originally requested path; `getLogoutUrl()` — SSO logout URL. |

Sub-package: `com.sohu.cache.login.impl` (`DefaultLoginComponent`).

## How it's wired
Registered by `com.sohu.cache.DefaultCustomConfiguration` as `@Bean("loginComponent") @ConditionalOnMissingBean`. `cachecloud-web` injects it in two places: `com.sohu.cache.web.controller.LoginController` (`@Autowired(required = false)`, guarded by a `loginComponent != null` check) and `com.sohu.cache.web.service.impl.UserLoginStatusCookieServiceImpl` (plain `@Autowired`).

## Dependencies
- Uses: `javax.servlet.http.HttpServletRequest` (from `spring-boot-starter-web`'s embedded Tomcat).
- Used by: `com.sohu.cache.web.controller.LoginController` — `passportCheck` on `/manage/loginIn`; `com.sohu.cache.web.service.impl.UserLoginStatusCookieServiceImpl` — `getEmail`, `getRedirectUrl`, `getLogoutUrl`, re-exposed as `getUserNameFromTicket`, `getRedirectUrl`, `getLogoutUrl` on `UserLoginStatusService`.

## Notes
- What the web module expects:
  - `passportCheck` returning `true` means credentials accepted; the app then still requires the user to exist in `app_user` with a type other than "no user" (`AppUserTypeEnum.NO_USER`), and with type admin if the "admin" box was ticked.
  - `getEmail` should return an address containing `@`; the user name is taken as the part before `@`. Any other result (including `null`) makes `IndexController` ignore the `ticket` request parameter.
  - `getRedirectUrl` is used by `ManageUserLoginInterceptor`, `FrontUserLoginInterceptor` and `AppAndInstanceAuthorityInterceptor` as the `sendRedirect` target for unauthenticated requests.
  - `getLogoutUrl` is only reachable through `UserLoginStatusService.getLogoutUrl()`, whose sole call site in `LoginController.logout` is commented out; the logout endpoint hard-codes a redirect to `/manage/login`.
- There is no `com.sohu.cache.login` package in `cachecloud-web`.
