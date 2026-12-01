# `com.sohu.cache.ssh`

Module: `cachecloud-web` · Remote shell execution and file copy on managed hosts over Apache MINA sshd.

## Purpose
All SSH access to Redis/machine hosts goes through this package. It opens pooled MINA `ClientSession`s, runs commands with stdout/stderr capture and timeouts, uploads files with scp, and derives host statistics (CPU, memory, disk, load) from `top`/`/proc/meminfo`/`mount`/`df` output. Touch it to change how CacheCloud authenticates to hosts, how sessions are pooled, or how command output is parsed.

## Key classes
| Class | Role |
|---|---|
| `SSHTemplate` | `@Component`. `execute(ip, port, user, password, callback)` borrows a `ClientSession` from `clientSessionPool` (key `SSHMachineInfo`), runs the `SSHCallback` against an `SSHSession`, and returns the session to the pool. Holds nested types `SSHSession` (`executeCommand`, `scp*`), `Result` (success flag / stdout / exception), `SSHCallback`, `LineProcessor`, `DefaultLineProcessor`. |
| `SSHSessionPooledObjectFactory` | commons-pool2 `KeyedPooledObjectFactory<SSHMachineInfo, ClientSession>`: owns the single `SSHClient`, opens and authenticates sessions (password or public key per the key's `authType`), validates (`isClosed`) and closes them. |
| `SSHClient` | Thin wrapper over a MINA `SshClient`: user/password/port/connect-timeout/private-key settings, key loading, `IGNORE` heartbeat every 10 s, `connect(ip)`. |
| `SSHMachineInfo` | Pool key: `ip`, `username`, `authType`, `password` (Lombok `@Data @Builder`, explicit equals/hashCode). |
| `SSHService` / `SSHServiceImpl` | `@Service` facade over `SSHTemplate`: `execute`, `executeWithResult`, `scpFileToRemote`, `isPortUsed` (runs `ps -ef` and greps for the port), `getSshPort` (always `ConstUtils.SSH_PORT_DEFAULT`). Overloads without credentials use `ConstUtils.USERNAME/PASSWORD`. |
| `SSHUtil` | `@Component` exposing static equivalents of `SSHService` (through a static `SSHTemplate` set in `@PostConstruct`) plus `getMachineInfo`, which parses host command output into `MachineStats`. |

## How it's wired
`SSHTemplate`, `SSHServiceImpl` and `SSHUtil` are component-scanned. `clientSessionPool` is the `@Bean` from `com.sohu.cache.configuration.SSHPoolConfig`, which instantiates `SSHSessionPooledObjectFactory`; its constructor creates and starts the one shared `SSHClient`. `SSHClient`, `SSHMachineInfo` and the factory are plain objects.

## Dependencies
- Uses: `org.apache.sshd:sshd-core` and `sshd-scp` 2.9.2, `commons-pool2`; `com.sohu.cache.util.ConstUtils` (`USERNAME`, `PASSWORD`, `SSH_PORT_DEFAULT`, `SSH_AUTH_TYPE`, `PUBLIC_KEY_PEM`, `SSH_CONNECTION_TIMEOUT`), `com.sohu.cache.web.enums.SshAuthTypeEnum`, `com.sohu.cache.dao.MachineDao`, `MachineInfo`/`MachineStats` from `com.sohu.cache.entity`, `com.sohu.cache.exception`.
- Used by:
  - `SSHService`: `com.sohu.cache.machine.impl.MachineCenterImpl`, `com.sohu.cache.redis.impl` (`RedisCenterImpl`, `RedisDeployCenterImpl`, `RedisConfigTemplateServiceImpl`), `com.sohu.cache.task.BaseTask`, `com.sohu.cache.web.controller` (`InstanceManageController`, `ResourceController`), `com.sohu.cache.web.service.impl` (`MigrateServiceImpl`, `ResourceServiceImpl`), `com.sohu.cache.stats.app.impl.RedisShakeCenterImpl`.
  - `SSHUtil`: `com.sohu.cache.machine` (`MachineCenterImpl`, `PortGenerator`), `com.sohu.cache.redis.impl` (`RedisCenterImpl`, `RedisConfigTemplateServiceImpl`), `com.sohu.cache.stats.app.impl` (`AppDataMigrateCenterImpl`, `RedisMigrateToolCenterImpl`, `RedisShakeCenterImpl`), `com.sohu.cache.web.controller.AppDataMigrateController`, `com.sohu.cache.web.service.impl` (`AppRedisCommandCheckServiceImpl`, `AppScrollRestartServiceImpl`, `ResourceServiceImpl`).
  - `SSHTemplate` directly: `com.sohu.cache.server.ServerStatusCollector` (the single-arg `execute(ip, callback)`), `com.sohu.cache.server.nmon.NMONService`, `RedisDeployCenterImpl`, `RedisConfigTemplateServiceImpl`, `RedisShakeCenterImpl`, `BaseTask`, `MachineSyncTask`, `PackCompileTask`, `ResourceServiceImpl`.

## Notes
- Only Apache MINA sshd is used. The root `pom.xml` still declares unused `ganymed.ssh.version` and `sshj.version` properties and `logback-spring.xml` keeps commented-out `net.schmizz.sshj` logger entries, but no code or dependency references either library.
- The `port` argument is effectively ignored: `SSHSessionPooledObjectFactory.makeObject` always connects on `ConstUtils.SSH_PORT_DEFAULT`, and the port is neither part of the pool key nor forwarded to `SSHClient`. `getSshPort(ip)` therefore cannot select another port.
- Auth type is global, not per call: `SSHTemplate.execute` always stamps `ConstUtils.SSH_AUTH_TYPE` onto the key, so per-call credentials never switch between password and key. `PASSWORD` uses the key's password; `PUBLIC_KEY` loads `ConstUtils.PUBLIC_KEY_PEM` (default `/opt/ssh/id_rsa`). Those `ConstUtils` values are set from the config table by `com.sohu.cache.web.service.impl.ConfigServiceImpl` (`cachecloud.machine.ssh.name/password/port`, `cachecloud.ssh.auth.type`, `cachecloud.public.key.pem`), with defaults `cachecloud`/`cachecloud`/22/`PUBLIC_KEY`.
- Timeouts: `executeCommand` verifies channel open within `timoutMillis` (default 10 s; `SSHUtil.execute(ip, cmd, null)` passes 30 s) but then waits for channel close with no limit; connect/auth verification uses `SSH_CONNECTION_TIMEOUT` (5000 ms); the pool's `maxWaitMillis` is 30000.
- Result conventions: a command producing no stdout lines is reported failed only when stderr is non-empty (`Result(false, stderr)`), otherwise `Result(true, null)`. Exceptions inside `executeCommand`/`scp` are caught and returned as `Result(exception)`; only session borrow/callback failures surface as `SSHException`.
- `scpToDir`/`scpToFile` default to mode `0744`; `scpToFile(..., mode)` ignores its `mode` argument (hardcoded `0744`), while `SSHServiceImpl.scpFileToRemote` passes `0644`.
- `SSHUtil`'s static methods require the Spring context to have run its `@PostConstruct`; before that the static `SSHTemplate` is null.
- Dead code: `SSHTemplate.CONNCET_TIMEOUT`; `SSHClient.connect(ip)` and `serverOPTimeout`; `SSHUtil.COMMAND_TOP`, `COMMAND_DF_LH`, `COMMAND_MEM`; `SSHServiceImpl`'s private `matchMemLineNumber`/`getUsCpu`/`matchCpuLine` (duplicates of `SSHUtil`'s) and its public `getMachineInfo`/`getAppId` (no callers; `appNameIdMap` is never populated, so `getAppId` always returns `null`).
- `isPortUsed` is implemented twice (`SSHUtil` and `SSHServiceImpl`) and matches the port number anywhere in a `ps -ef` line.
