# `com.sohu.cache.alert.bean`

Module: `cachecloud-web` · Input DTO passed to every alert strategy.

## Purpose
A single POJO bundling the two inputs a strategy needs: the `StandardStats` snapshot of one instance for one collection minute, and that instance's `InstanceInfo`. Touch it only when a strategy needs more context than these two objects provide.

## Key classes
| Class | Role |
|---|---|
| `AlertConfigBaseData` | POJO with `standardStats` (`com.sohu.cache.entity.StandardStats`: `infoJson`, `diffJson`, `clusterInfoJson` of one `ip:port` for one minute) and `instanceInfo` (`com.sohu.cache.entity.InstanceInfo`). |

## How it's wired
Not a bean. Created with `new` for every (config, instance) pair in `InstanceAlertConfigServiceImpl.dealInstanceAlert` (`com.sohu.cache.stats.instance.impl`).

## Dependencies
- Uses: `com.sohu.cache.entity` (`StandardStats`, `InstanceInfo`).
- Used by: `com.sohu.cache.alert.strategy` (second parameter of every `AlertConfigStrategy.checkConfig`); built in `com.sohu.cache.stats.instance.impl.InstanceAlertConfigServiceImpl`.

## Notes
- Strategies never consult `instanceInfo` to make a decision; they only use it to stamp `appId`/`instanceInfo` onto the `InstanceAlertValueResult` they return. All decisions come from `standardStats`.
