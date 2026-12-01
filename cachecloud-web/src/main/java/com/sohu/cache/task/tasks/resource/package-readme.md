# `com.sohu.cache.task.tasks.resource`

Module: `cachecloud-web` · Compile a Redis source package into a binary resource package and upload it to the resource repository host.

## Purpose
Holds `PackCompileTask`, the task behind the resource-management compile action: download the source tarball on a build container, `make`, back up and upload the resulting binary package, and mark the resource as pushed. Touch it to change how resource packages are built or where they are uploaded.

## Key classes
| Class | Role |
|---|---|
| `PackCompileTask` | Steps `init` → `checkSshEnv` → `compile` → `bakResource` → `uploadResource` → `compileOver`. Params `resource_id`, `repository_id`, `container_ip`, `user_info_key` (operator name only). `checkSshEnv` marks the resource `PushEnum.COMPILEING` and, for public-key SSH, checks that `/opt/cachecloud/ssh/id_rsa` exists on the container. `compile` runs `wget` + `tar` + `make` in `ConstUtils.REDIS_COMPILE_BASE_DIR/<resource>` (`/opt/cachecloud/compile/`) with a 10-minute timeout. `bakResource` copies an existing `<name>-make.tar.gz` on the repository host (the repository resource's `name` is used as its IP) into a `bak/` folder with a timestamp and the operator. `uploadResource` tars the build directory and `scp`s the archive to `repository.dir + resource.dir`, using `sshpass -p ConstUtils.PASSWORD` or the private key depending on `ConstUtils.SSH_AUTH_TYPE`. `compileOver` removes the build directory and sets the resource to `PushEnum.YES` with `lastmodify` and `username` via `resourceDao.update`. |

## How it's wired
`@Component("PackCompileTask") @Scope("prototype")`; the bean name is exposed as `TaskConstants.PACK_COMPILE_TASK`. Enqueued by `ResourceController` via `TaskService.addResourceCompileTask` with `app_id = -1`, `parent_task_id = -1` and an empty `important_info`.

## Dependencies
- Uses: `com.sohu.cache.task`, `com.sohu.cache.task.constant` (`TaskConstants`, `PushEnum`), `com.sohu.cache.ssh` (`SSHService`, `SSHTemplate`), `com.sohu.cache.dao.ResourceDao`, `com.sohu.cache.web.service.ResourceService.getRespositoryUrl`, `com.sohu.cache.entity.SystemResource`, `com.sohu.cache.util.ConstUtils` (`REDIS_COMPILE_BASE_DIR`, `USERNAME`, `PASSWORD`, `SSH_AUTH_TYPE`), `com.sohu.cache.web.enums.SshAuthTypeEnum`, `com.sohu.cache.web.util.DateUtil`.
- Used by: `com.sohu.cache.web.controller.ResourceController`, `com.sohu.cache.task.impl.TaskServiceImpl`.

## Notes
- Shell commands are `String.format` templates with hard-coded paths. `uploadResource` logs a failed `scp` but still returns `SUCCESS`, so the task only fails on an `SSHException`; the resource is then still marked `PushEnum.YES`.
- `checkSshEnv` returns `ABORT` on any exception; `compileOver` ignores a failure of the cleanup command.
- `respositoryUrl` is fetched and logged in `compile`, but the download uses `resource.getUrl()` instead.
