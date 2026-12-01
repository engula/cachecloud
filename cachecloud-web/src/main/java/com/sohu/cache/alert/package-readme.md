# `com.sohu.cache.alert`

Module: `cachecloud-web` · Root of the web-module alert tree: one service interface plus the `bean`, `impl` and `strategy` sub-packages.

## Purpose
This package tree is the *evaluation* side of alerting, not the delivery side. It holds the per-instance threshold checks ("does this Redis metric breach this configured rule?", in `strategy/`), a pass-through service for the instance fault list shown in the UI, and the `BaseAlertService` that the `inspect` package uses to reach the notification channels. Nothing here runs on a schedule by itself: the strategies are invoked every minute by `com.sohu.cache.stats.instance.impl.InstanceAlertConfigServiceImpl`, and the fault service by `com.sohu.cache.web.controller.InstanceController`.

## Key classes
| Class | Role |
|---|---|
| `InstanceAlertService` | Interface with one method, `getListByInstId(int instId)` → `List<InstanceFault>`. |

## Sub-packages
| Package | Role |
|---|---|
| `com.sohu.cache.alert.bean` | `AlertConfigBaseData`, the input DTO handed to every strategy |
| `com.sohu.cache.alert.impl` | `InstanceAlertServiceImpl`; `BaseAlertService` (shared superclass of all inspectors) |
| `com.sohu.cache.alert.strategy` | `AlertConfigStrategy` plus 22 concrete strategies, one per alertable Redis statistic |

## How it's wired
Nothing at this level. The only implementation of `InstanceAlertService` is `com.sohu.cache.alert.impl.InstanceAlertServiceImpl` (`@Service`).

## Dependencies
- Uses: `com.sohu.cache.entity.InstanceFault` (return type).
- Used by: `com.sohu.cache.web.controller.InstanceController` (`/instance/fault` → view `instance/instanceFault`).

## Notes
- **Two packages share this name.** `com.sohu.cache.alert` **in `cachecloud-custom`** is the pluggable *sender* side: it declares `EmailComponent` and `WeChatComponent`, whose defaults (`DefaultEmailComponent`/`DefaultWeChatComponent`, registered by `DefaultCustomConfiguration` as `emailComponent`/`weChatComponent` with `@ConditionalOnMissingBean`) only log "Please implement the ... logic." and return `true`. Deployments override them by defining beans with the same names. The web-module class that *calls* those interfaces is `com.sohu.cache.alert.impl.BaseAlertService`.
- No scheduler, deduplication or recovery detection lives in this tree. Strategies are pure functions of (one config row, one minute of stats); recording to `app_alert_record` and mailing happen in `InstanceAlertConfigServiceImpl` and in `com.sohu.cache.inspect.impl`.
