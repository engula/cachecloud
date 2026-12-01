# `com.sohu.cache.interceptor`

Module: `cachecloud-web` · MVC interceptors enforcing login and per-application authorization.

## Purpose
Three `HandlerInterceptorAdapter`s guard the front-end URLs (`/admin`, `/client`, `/server`) and the admin URLs (`/manage`, ...): they resolve the logged-in user from the login cookie, redirect anonymous or unregistered users, require the admin role on management paths, and check that a regular user belongs to the application named by the `appId` (or the application owning `instanceId`) request parameter. Touch this package to change which URLs are protected or how authorization is decided.

## Key classes
| Class | Role |
|---|---|
| `FrontUserLoginInterceptor` | Login required; sets `userInfo` and `uri` request attributes for the view. Mapped to `/admin/app/*`, `/admin/instance/*`, `/client/show/**`, `/server/*`. |
| `ManageUserLoginInterceptor` | Login plus `AppUserTypeEnum.ADMIN_USER` required, otherwise redirect. Mapped to 15 `/manage/...` patterns plus `/import/app/*` and `/data/migrate/**`. |
| `AppAndInstanceAuthorityInterceptor` | For non-admin users on `/admin/app/*` and `/admin/instance/*`: checks the user appears in the app's `AppToUser` list (for `instanceId`, via the instance's `appId`); redirects to `/web/resource/noPower?appId=...` otherwise. |

## How it's wired
Declared as `<bean>`s inside `<mvc:interceptors>` in `spring/spring-mvc.xml` (no stereotype annotations); their `@Autowired` collaborators are resolved from the context. Registration order: `FrontUserLoginInterceptor`, `ManageUserLoginInterceptor`, `AppAndInstanceAuthorityInterceptor`. The first and third both cover `/admin/app/*` and `/admin/instance/*`, so both run for those paths.

## Dependencies
- Uses: `com.sohu.cache.web.service.UserLoginStatusService` (`getUserNameFromLoginStatus`, `getRedirectUrl`, `getRegisterUrl`), `com.sohu.cache.web.service.UserService` (`getByName`), `com.sohu.cache.web.service.AppService` (`getAppToUserList`), `com.sohu.cache.stats.instance.InstanceStatsCenter` (`getInstanceInfo`), entities `AppUser`/`AppToUser`/`InstanceInfo` from `com.sohu.cache.entity`, `com.sohu.cache.constant.AppUserTypeEnum`.
- Used by: `spring-mvc.xml` only.

## Notes
- User type conventions: `-1` = not yet registered (redirect to the register URL), `0` = admin, `2` = regular user.
- Login resolution is delegated to `UserLoginStatusService` (cookie `CACHE_CLOUD_USER_STATUS`, AES-decrypted). In the `local` profile `UserLoginStatusCookieServiceImpl.getUserNameFromLoginStatus` returns `admin` without looking at a cookie.
- `AppAndInstanceAuthorityInterceptor` repeats the login checks itself rather than relying on `FrontUserLoginInterceptor` having run first.
- In `AppAndInstanceAuthorityInterceptor.checkUserAppPower` the redirect is issued but `preHandle` still returns `true`, so the handler is not short-circuited; when an application has no `AppToUser` rows the check passes silently. The `InstanceInfo` looked up for `instanceId` is dereferenced without a null check.
- Only the request parameters `appId`/`instanceId` are inspected; paths alone never grant or deny access.
