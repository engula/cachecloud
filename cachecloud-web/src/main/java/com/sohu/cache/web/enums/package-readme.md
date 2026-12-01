# `com.sohu.cache.web.enums`

Module: `cachecloud-web` · Enumerations shared across the web layer (and the task/stats/machine packages that use them).

## Purpose
Twenty-seven enums that give names to the integer/string codes stored in the database or passed between controllers, services and the task engine (app type, alert type, success/fail, restart status, machine sync state, ...), plus one non-enum holder class, `WebClients`. Add a constant here when a new code is persisted, or when a controller and a non-web package must agree on a value: many of these types are referenced from `com.sohu.cache.task`, `com.sohu.cache.stats`, `com.sohu.cache.machine` and `com.sohu.cache.redis`, so the package is effectively application-wide rather than controller-only.

## Key classes
### Login and users
| Class | Role |
|---|---|
| `LoginEnum` | Outcome of `/manage/loginIn`: `LOGIN_SUCCESS(1)`, `LOGIN_WRONG_USER_OR_PASSWORD(0)`, `LOGIN_USER_NOT_EXIST(-1)`, `LOGIN_NOT_ADMIN(-2)`; carried by `com.sohu.cache.entity.LoginResult`, set by `LoginController`. |
| `AdminEnum` | Whether the login form's admin box was ticked (`IS_ADMIN(1)`/`NOT_ADMIN(0)`); only echoed back to the login page. |

### Apps, deployment and operations
| Class | Role |
|---|---|
| `AppTypeEnum` | `app_desc.type`: `TWEMPROXY(1)`, `REDIS_CLUSTER(2)`, `CODIS(3)`, `PIKA(4)`, `REDIS_SENTINEL(5)`, `REDIS_STANDALONE(6)`, `MEMCACHED(7)`, `PIKA_SENTINEL(8)`; `getByType`. Also used by `AppDesc`. |
| `UseTypeEnum` | Machine deployment type `Machine_special(0)`/`Machine_test(1)`/`Machine_mix(2)`; drives machine selection in `AppServiceImpl.generateDeployInfo`. |
| `DeployInfoEnum` | String result codes of `generateDeployInfo`: `success`, `empty:error`, `exception:error`, `param:error`, `machine_num:error`. |
| `NodeEnum` | `DeployInfo.type`: redis(1), sentinel(2), twemproxy(3), pika(4) node. |
| `RedisOperateEnum` | Result of redis start/shutdown: `FAIL(0)`, `OP_SUCCESS(1)`, `ALREADY_SUCCESS(2)`. |
| `MasterSlaveExistEnum` | Which members of a master/slave pair are present in a rolling-restart step (`NONE`, `MASTER`, `SLAVE`, `MASTRE_SLAVE`); carried by `MasterSlaveGroupBo`. |
| `ConfigRestartOperateEnum` | Operation of a config/restart request: `RESTART(0)`, `CONFIG_RESTART(1)`, `CONFIG(2)`. |
| `RestartStatusEnum` | `config_restart_record.status`: `WAITING(0)`, `RUNNING(1)`, `SUCCESS(2)`, `FAIL(3)`, `NEED_RESTART(4)`, `RESTART_AFTER_CONFIG(5)`, `INTERUPT(6)`. |
| `AppImportStatusEnum` | `app_import.status` codes for the import flow (0/1/2/3 plus 11-12, 20-23, 31-33 sub-steps); only `ImportAppController`. |
| `MachineTaskEnum` | Container machine sync state written to `machine_relation.is_sync`: `UNSYNC(0)`, `SYNCED(1)`, `SYNCING(-1)`, `SYNC_FAILED(-2)`. |
| `PodStatusEnum` | `machine_relation.status`: `OFFLINE(0)`/`ONLINE(1)`. |
| `SshAuthTypeEnum` | `cachecloud.ssh.auth.type`: `PASSWORD(1)`, `PUBLIC_KEY(2)`; read by `ConstUtils` and `SSHSessionPooledObjectFactory`. |

### Alerting
| Class | Role |
|---|---|
| `AlertTypeEnum` | 16 alert kinds (`INSTANCE_RUNNING_STATE_CHANGE` ... `APP_SHARD_DISK_USED_RATIO`), each with `visibleType` (0 all users, 1 admin only) and `importantLevel` (0/1/2); selects the record shape in `AppAlertRecordServiceImpl.saveAlertInfoByType`. |
| `ImportantLevelTypeEnum` | `NORMAL(0)`/`IMPORTANT(1)`/`URGENT(2)` with `getInfoByType`; used by `InstanceAlertConfigServiceImpl` for mail titles. |

### Checks and client flags
| Class | Role |
|---|---|
| `CompareTypeEnum` | `EQUAL(1)`/`NOT_EQUAL(2)`/`LESS_THAN(3)`/`MORE_THAN(4)` for the redis config check (`AppRedisConfigCheckService`). |
| `CheckEnum` | Result of `MachineEnv.checkContainer`/`checkHost`: `CONSISTENCE(1)`, `INCONSISTENCE(2)`, `EXCEPTION(3)`. |
| `ClientTypeEnum` | Redis `CLIENT LIST` flag letters (`N`, `S`, `P`, `O`, `U`, ...) with Chinese descriptions; `getDesc(flags)`. Used by `RedisCenterImpl`. |

### Statistics / overview
| Class | Role |
|---|---|
| `MachineMemoryDistriEnum` | Memory-usage buckets (`0_1` ... `100_1000`, each also with a `type` 2-9); `getRightPercentDistri(percent)` used by `MachineCenterImpl` for the memory-distribution chart. |
| `StatEnum` | Keys of the overview map built by `AppStatsCenterImpl` and read by `TotalManageController` (`effetiveAppCount`, `totalInstanceCount`, `redisDistribute`, `roomMemoryDistribute`, ...). |
| `TriggerStateEnum` | Quartz trigger states (`WAITING`, `ACQUIRED`, `PAUSED`, `BLOCKED`, `ERROR`) passed to `QuartzDao.getTriggerStateCount` by `TotalManageController`. |

### Generic status
| Class | Role |
|---|---|
| `SuccessEnum` | The ubiquitous result code: `ERROR(-1)`, `FAIL(0)`, `SUCCESS(1)`, `REPEAT(2)`, `INSTALLED(3)`, `NO_REPEAT(4)`, with Chinese `info()`. Returned by most `com.sohu.cache.web.service` methods and written verbatim to the response by controllers (38 files reference it). |
| `BooleanEnum` | Tri-state `OTHER(-1)`/`FALSE(0)`/`TRUE(1)` (e.g. `RedisCenter.isMaster`). |
| `WebClients` | Not an enum: static `List<String> webClientIpList` cache filled by `WebClientComponent`. |

### Defined but unused
| Class | Role |
|---|---|
| `AppOrderByEnum` | App-list sort keys by hit percentage; no references outside this package. |
| `RedisVersionEnum` | Mix of version, bind and install codes; no references outside this package. |

## How it's wired
Plain Java enums, no Spring involvement. Note the inconsistent accessors: `SuccessEnum`, `LoginEnum`, `AdminEnum` and `StatEnum` expose `value()`/`info()` (methods) and `MachineMemoryDistriEnum` exposes public `MAP`, while the rest use `getValue()`/`getType()`/`getInfo()` getters. Controllers put the numeric `value()` into the model (e.g. `success`, `admin` on the login page).

## Dependencies
- Uses: `MachineMemoryDistriEnum` imports `org.apache.commons.lang.math.NumberUtil`; `WebClients`/`ImportantLevelTypeEnum` use `java.util`. Nothing else.
- Used by: `com.sohu.cache.web.controller`, `com.sohu.cache.web.service.impl`, `com.sohu.cache.web.vo`, `com.sohu.cache.web.util.AppEmailUtil`, `com.sohu.cache.entity` (`AppDesc`, `LoginResult`, `InstanceInfo`, `MachineRelation`), `com.sohu.cache.task` (`TaskServiceImpl`, `BaseTask`, `MachineSyncTask`, `TopologyExamTask`, `PackCompileTask`), `com.sohu.cache.stats.*`, `com.sohu.cache.machine.impl`, `com.sohu.cache.redis.impl`, `com.sohu.cache.inspect.impl`, `com.sohu.cache.util.ConstUtils`, `com.sohu.cache.ssh.SSHSessionPooledObjectFactory`.

## Notes
- `AlertTypeEnum.getByType(int)` is copy-pasted from `AppTypeEnum`: its `MAP` is `Map<Integer, AppTypeEnum>` and it returns an `AppTypeEnum`, not an `AlertTypeEnum`. It has no callers.
- Several copy-pasted Javadoc headers are wrong: `MasterSlaveExistEnum` is documented as "应用类型" (app type), and `AlertTypeEnum` labels both `INSTANCE_MINUTE_MONITOR(4)` and `APP_MINUTE_MONITOR(8)` as "实例分钟报警" (the latter is deliberately ignored by `AppAlertRecordServiceImpl`).
- `ClientTypeEnum` includes a non-Redis constant `Method("method", "method")`, and `getDesc(String flags)` returns the bare flag letter when there is no match.
- `MachineMemoryDistriEnum.BETWEEN_75_TO_100_PERCENT` is actually the `75_90` / `75-90%` bucket (the following constant is `90_100`); `getRightPercentDistri` returns `null` for 1000 and above.
