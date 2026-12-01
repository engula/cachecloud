# `com.sohu.cache.utils` (cachecloud-custom)

Module: `cachecloud-custom` · single global flag that switches the default password check on.

## Purpose
`EnvCustomUtil` holds one field, `public static boolean pwdswitch = false` (comment "是否启用默认密码" — whether to enable the default password). When `true`, `DefaultLoginComponent.passportCheck` validates credentials over HTTP against `/manage/loginCheck`, and `cachecloud-web` expects the super-admin password in MD5 form and passes the flag to its login, registration and user-list views.

## Key classes
| Class | Role |
|---|---|
| `EnvCustomUtil` | Static flag holder; no methods, no Spring annotations. |

## How it's wired
Not a Spring bean and not bound to configuration; read as a plain static from both modules. Nothing in the repository assigns it, so it stays `false` unless changed in source.

## Dependencies
- Uses: nothing.
- Used by: `com.sohu.cache.login.impl.DefaultLoginComponent` (this module, in `passportCheck`); `cachecloud-web` `com.sohu.cache.web.controller.LoginController` — on `/manage/loginIn` selects `MD5Util.string2MD5(ConstUtils.SUPER_ADMIN_PASS)` as the expected super-admin password instead of the plain constant, and exposes the flag as model attribute `pwdswitch` to the `manage/login` view; `com.sohu.cache.web.controller.UserController` and `com.sohu.cache.web.controller.UserManageController` — expose the same model attribute to the user registration and user list views.

## Notes
- `cachecloud-web` has no `com.sohu.cache.utils` package; its utilities live in `com.sohu.cache.util` (singular) and `com.sohu.cache.web.util`.
- The flag is not exposed through the system configuration table (`ConfigServiceImpl` does not touch it); it can only be changed in source.
