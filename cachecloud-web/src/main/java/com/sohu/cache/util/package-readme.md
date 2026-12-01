# `com.sohu.cache.util`

Module: `cachecloud-web` · Static helpers and the global constant holder shared across the application.

## Purpose
Grab-bag of stateless utilities. The important one is `ConstUtils`: app type codes, default remote paths, alert thresholds, Redis key builders, and the mutable statics that mirror the `system_config` table at runtime. Around it are string/number/JSON helpers, cron and collect-time math, a small retry helper, and the OS/nmon lookup used when provisioning machines. Touch it when you need a shared constant or a helper with no better home.

## Key classes
| Class | Role |
|---|---|
| `ConstUtils` | Constant holder: app type codes (`CACHE_TYPE_REDIS_CLUSTER` 2, `CACHE_REDIS_SENTINEL` 5, `CACHE_REDIS_STANDALONE` 6, `CACHE_REDIS_TWEMPROXY` 7, `CACHE_PIKA_SENTINEL` 8, `CACHE_PIKA_TWEMPROXY` 9), stats dbType names `REDIS`/`MACHINE`, `COLLECT_TIME` map key, remote install dirs, alert thresholds, SSH defaults, tool paths, Redis key builders (`cc:taskflow:`, `cc:key:*`), and a `DEFAULT_*` counterpart for every runtime-overridable setting. |
| `TypeUtil` | Predicates over the app type codes (`isRedisCluster`, `isRedisSentinel`, `isRedisDataType`, ...). |
| `ScheduleUtil` | Cron expressions spread by `appId % 50` / `hostId % 50`, collect-time (`yyyyMMddHHmm`) arithmetic, start-of-day stamps. |
| `IdempotentConfirmer` | Abstract `execute()` with a `run()` that retries up to 3 times (constructor arg) and logs/swallows exceptions. |
| `StringUtil`, `IntegerUtil`, `NumberUtil`, `ObjectConvert`, `MapUtil`, `JsonUtil`, `Pair`, `NamedArg` | Null-safe string helpers (`isBlank`, `trimToEmpty`, `replaceSequenced` for `{0}` placeholders, `join`), parse-with-default, `linkIpAndPort`/`percentToDouble`, map-to-bean via commons-beanutils, Jackson `toJson`/`fromJson` (null on error), a `Pair` copied from JavaFX. |
| `AppKeyUtil`, `MD5Util` | `genSecretKey(appId)`: MD5 hex of the sorted chars of `appId + APP_SECRET_BASE_KEY`; `string2MD5` (chars cast to bytes, not UTF-8) and the reversible XOR-with-`'t'` `convertMD5`. |
| `EnvUtil` | Profile predicates (`isOnline`, `isDev`, `isLocal`, `isTest`, `isOpen`). |
| `PandectUtil` | Static in-memory cache for the overview statistics page with a `getFromMysql()` expiry check. |
| `RedisConstUtils` | Redis install script dir, package suffixes, version prefix, install log path. |
| `OSFactory`, `NMONFileFactory` | Parse `uname`/`/etc/issue` into an `OS` (`com.sohu.cache.server.data`) and locate the matching nmon binary. |
| `DemoCodeUtil` | Hard-coded, HTML-escaped client integration snippets for the app detail page (`getCode`, `getSpringConfig`, `getRestAPI`, `getDependencyRedis`). |

## How it's wired
All static, no Spring beans. `ConstUtils` is mutated at runtime by other services (see Notes); everything else is pure functions.

## Dependencies
- Uses: `com.sohu.cache.entity` (`SystemResource`, `InstanceInfo`), `com.sohu.cache.server.data` (`OS`, `OSInfo`), `com.sohu.cache.web.enums.SshAuthTypeEnum`, `com.sohu.cache.constant` (`BaseConstant`, `EmptyObjectConstant`); Jackson, commons-lang, commons-beanutils, Guava `Sets`, Spring `DigestUtils`/`Environment`.
- Used by: every package. Heaviest users are `com.sohu.cache.web.controller`, `com.sohu.cache.task`, `com.sohu.cache.ssh` (`ConstUtils.USERNAME`/`PASSWORD`/`SSH_PORT_DEFAULT`), `com.sohu.cache.alert.strategy` and `com.sohu.cache.schedule.jobs` (time helpers). `OSFactory`/`NMONFileFactory` are used only by `com.sohu.cache.server.nmon.NMONService`.

## Notes
- `ConstUtils` mixes `final` constants with **mutable** statics overwritten at runtime: `ConfigServiceImpl` (`com.sohu.cache.web.service.impl`, `@PostConstruct` and `reloadSystemConfig()` run every 30 s by `SystemConfigRefreshJob`) copies `system_config` keys into `USERNAME`, `PASSWORD`, `SSH_PORT_DEFAULT`, `SSH_AUTH_TYPE`, `PUBLIC_KEY_PEM`, `PUBLIC_USERNAME`, `SUPER_ADMIN_*`, `SUPER_MANAGER`, `LEADER_EMAIL_LIST`, `CONTACT`, `MEMORY_USAGE_RATIO_THRESHOLD`, `CACHECLOUD_BASE_DIR` (`cachecloud.base.dir`), `APP_CLIENT_CONN_THRESHOLD`, `WHETHER_SCHEDULE_CLEAN_DATA`, `MACHINE_STATS_CRON_MINUTE`; `ResourceServiceImpl` fills `REDIS_RESOURCE`; `RedisShakeCenterImpl` sets `REDIS_SHAKE_HOME`. Code that caches a `ConstUtils` value at class-init time (e.g. the `static final` directory strings in `com.sohu.cache.protocol.MachineProtocol`) does not see later changes.
- Redis key prefixes built here: `cc:taskflow:{id}`, `cc:key:{idle|type|ttl|valueSize}:{appId}:{auditId}`, `cc:key:{scan|del|bigkey|idlekey|hotkey|slotAnalysis|scanClean}:{taskId}:{hostPort}`.
- `ConstUtils.CACHECLOUD_VERSION` is `3.2.0`. `DEFAULT_REDIS_SERVER_BASE_PORT` is 6400 (used by `InstancePortServiceImpl` port formulas) while `PortGenerator` in `com.sohu.cache.machine` starts Redis port discovery at 6379.
- `BaseConstant.WORD_SEPARATOR` (`char` 2) makes `StringUtil.isBlank` return false and `trimToEmpty` return the input unchanged for strings containing it; `StringUtil.join` uses it as the delimiter.
- `PandectUtil.getFromMysql()` expires after 2 minutes although its javadoc says 1 hour; the backing map is a plain static `HashMap`.
- `EnvUtil` also tests for `test-sohu`, `local-sohu` and `open-sohu`, but only `local`, `test`, `online` and `open` `application-*.yml` files exist.
- Dead or single-use: `DemoCodeUtil` is referenced nowhere; `NamedArg` only by `Pair`; `MD5Util` only by `LoginController` (admin password check); `AppKeyUtil` only by `AppServiceImpl` (writes the app key).
- The Chinese javadoc in `StringUtil` is mojibake (GBK bytes read as UTF-8).
