# `com.sohu.cache.redis.enums`

Module: `cachecloud-web` · Enumerations describing Redis `INFO` fields, alert configuration, config-file templates, instance directories and the read-only console-command whitelist.

## Purpose
Constants with Chinese display descriptions and a few static lookup helpers. This is the single place where a Redis `INFO`/`CLUSTER INFO` field name, a `redis.conf` key, an alert metric key or an "allowed console command" is defined, so adding a metric, a config directive or a safe command means editing one of these enums.

## Key classes
| Class | Role |
|---|---|
| `RedisInfoEnum` | `INFO` fields grouped by section (`RedisConstant.Stats/Clients/Persistence/CPU/Memory/Replication`). The `needCalDif` flag marks cumulative counters (e.g. `keyspace_hits`, `used_cpu_sys`, `sync_full`) whose per-minute delta `RedisCenterImpl` computes; `getNeedCalDifRedisInfoEnumList()` exposes them. |
| `RedisClusterInfoEnum` | `CLUSTER INFO` fields (`cluster_state`, `cluster_slots_ok/pfail/fail`, bus message counters). |
| `RedisAlertConfigEnum` | Alert metric keys (`minute_*` prefixed for per-minute deltas, `master_slave_offset_diff`, `cluster_state`, …, plus `other_default_common_config`); list/map lookups used by `com.sohu.cache.stats.instance.impl.InstanceAlertConfigServiceImpl`. |
| `AppTypeToAlertTypeEnum` | Single value `REDIS_ALERT(0, ConstUtils.REDIS)`; `getAppTypeToAlertTypeEnum(String)`. |
| `InstanceAlertTypeEnum` | Alert scope: `ALL_ALERT`=1, `INSTANCE_ALERT`=2, `APP_ALERT`=3. |
| `InstanceAlertCheckCycleEnum` | Check period: 1 min, 5 min, 30 min, 1 hour, 1 day (values 1–5). |
| `InstanceAlertCompareTypeEnum` | Comparison operator: `<`, `=`, `>`, `!=` (values 1–4); `getInstanceAlertCompareTypeEnum(int)`. |
| `InstanceAlertStatusEnum` | Alert enabled flag: `YES`=1, `NO`=0. |
| `RedisConfigEnum` | ~45 `redis.conf` directives with defaults; values may hold `%d`/`%dmb` placeholders (`port`, `maxmemory`, `dbfilename`, `appendfilename`, `auto-aof-rewrite-percentage`) filled by `RedisConfigTemplateServiceImpl`; `get(String key)` lookup. |
| `RedisClusterConfigEnum` | `cluster-enabled`, `cluster-node-timeout` (15000), `cluster-slave-validity-factor`, `cluster-migration-barrier`, `cluster-config-file` (`nodes-%d.conf`), `cluster-require-full-coverage`. |
| `RedisSentinelConfigEnum` | Sentinel directives: `port`, `dir`, `sentinel monitor` (`%s %s %d %d`), `down-after-milliseconds` (20000), `failover-timeout` (180000), `parallel-syncs` (1); `%s` is the master name. |
| `DirEnum` | Per-instance directory kinds: `CONF_DIR`=1, `DATA_DIR`=2, `LOG_DIR`=3; the int is passed to `MachineCenter.getMachineRelativeDir`. |
| `RedisReadOnlyCommandEnum` | Whitelist of commands a non-test app may run from the console: native read commands (`get`, `hgetall`, `scan`, `info`, `memory`, …) plus RedisJSON (`JSON.GET`…), RediSearch (`FT.SEARCH`…), RedisBloom (`BF.*`, `CF.*`, `CMS.*`). `contains(String)` is the gate used by `RedisCenterImpl.executeCommand`. |

## How it's wired
Plain enums on the classpath; no Spring wiring.

## Dependencies
- Uses: `com.sohu.cache.constant.RedisConstant` (INFO sections), `com.sohu.cache.constant.SymbolConstant`, `com.sohu.cache.protocol.MachineProtocol` (`DATA_DIR` default for `dir`), `com.sohu.cache.util.ConstUtils`.
- Used by: `com.sohu.cache.redis.impl` (all config/INFO/whitelist enums), `com.sohu.cache.alert.strategy` (one strategy per `RedisInfoEnum`/`RedisClusterInfoEnum` metric), `com.sohu.cache.stats.instance.impl`, `com.sohu.cache.web.controller` (`AppController`, `InstanceAlertValueController`), `com.sohu.cache.web.service.impl`, `com.sohu.cache.machine.impl`, `com.sohu.cache.protocol`, `com.sohu.cache.task.tasks.install`.

## Notes
- `RedisReadOnlyCommandEnum.contains` strips **all spaces** from the submitted command and then does a case-insensitive *prefix* match against each whitelisted name. Any command whose name starts with a whitelisted name therefore passes (e.g. `GETSET` matches `get`), and `setrange` is itself listed although it writes.
- `RedisInfoEnum`'s class Javadoc says "Redis报警配置枚举" (alert config) although it enumerates INFO metrics — a copy-paste from `RedisAlertConfigEnum`.
- `RedisConfigEnum` defaults encode deployment choices (`appendonly yes`, `appendfsync everysec`, `maxmemory-policy volatile-lru`, `bind 0.0.0.0`, `slave-read-only yes`); they are only starting values, the effective values come from the `instance_config` template rows.
- The static `instanceAlertTypeEnumList` in `InstanceAlertTypeEnum` is built but never read.
