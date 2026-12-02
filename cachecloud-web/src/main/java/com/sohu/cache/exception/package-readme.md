# `com.sohu.cache.exception`

Module: `cachecloud-web` · The two custom checked exceptions used by the SSH layer.

## Purpose
Holds the module's only application-defined exceptions. `SSHException` is the single checked exception type declared by `com.sohu.cache.ssh` and every caller of it; `IllegalParamException` exists for invalid arguments but is barely used. Touch it only to add another exception type.

## Key classes
| Class | Role |
|---|---|
| `SSHException` | Thrown by `SSHService`, `SSHTemplate`, `SSHUtil` and their callers when a remote session cannot be obtained or arguments are invalid. Four standard constructors. |
| `IllegalParamException` | Invalid parameter. Its only `throw` is in `SSHUtil.getMachineInfo` for a blank `ip`, immediately wrapped into `SSHException`. |
| `CloudAdaptorException` | Unchecked (`RuntimeException`) structured error carrying `httpStatus`, `code`, `message`, and `data` from `cloud-provider-adaptor` calls or `CloudVmService` guards; translated to `GeneralResponse.error` by `CloudVmManageController`. |

## How it's wired
Plain classes; no Spring involvement.

## Dependencies
- Used by: `com.sohu.cache.ssh` (throws/wraps); `SSHException` is declared in signatures across `com.sohu.cache.machine`, `com.sohu.cache.redis`, `com.sohu.cache.task` (`BaseTask`, `MachineSyncTask`, `PackCompileTask`), `com.sohu.cache.stats.app`, `com.sohu.cache.web` (controllers/services). `IllegalParamException` has no other user.

## Notes
- Both extend `java.lang.Exception` (checked). There is no `@ControllerAdvice`/`@ExceptionHandler` anywhere in the module, so callers handle them individually.
