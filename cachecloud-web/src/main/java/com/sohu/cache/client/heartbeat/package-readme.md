# `com.sohu.cache.client.heartbeat`

Module: `cachecloud-web` · HTTP entry points used by the cachecloud-client SDK: topology/heartbeat lookups and statistics reporting.

## Purpose
Three controllers under two base paths; together they are the only HTTP surface of the client subsystem. The SDK polls them to learn which Redis nodes to connect to and posts its per-minute statistics to them. Despite the package name, the "heartbeat" is a plain topology GET that also records the caller's IP and client version.

## Key classes
| Class | Role |
|---|---|
| `RedisClientController` | `@RestController`, `/cache/client`. `GET /redis/cluster/{appId}.json`, `/redis/sentinel/{appId}.json`, `/redis/standalone/{appId}.json` → `AppClientService.getAppClientInfo(AppClientParams)`; `clientIp` from `IpUtil.getIpAddr(request)`, `clientVersion` from the query param. Returns a `Map` serialised to JSON. |
| `RedisClientOldController` | `@Controller`, `/cache/client`. Legacy `/redis/{cluster|sentinel|standalone}/old/{appId}.json`: same data assembled inline from `InstanceDao`, exposed via `Model` attributes (`status`, `message`, `shardInfo`, `sentinels`, `masterName`, `standalone`, `pkey`) and rendered as JSON by the `ContentNegotiatingViewResolver`. Also calls `clientVersionService.saveOrUpdateClientVersion`. |
| `RedisClientReportDataController` | `@Controller`, `/cachecloud/client`. `POST /v1/reportData/exception` and `POST /v1/reportData/command` (form params `clientVersion`, `stats`) → JSON validated into `AppClientReportModel`, optional `clientIpFilter`, then `DealClientReportService.deal`. Returns `ResponseEntity`: 201 `success`, 400 `reportWrong message`, 500 `message deal fail`. `POST /reportData.json` is an empty handler. |

## How it's wired
Component-scanned (`@RestController`/`@Controller`); dependencies injected by type (`@Autowired`) or by bean name (`@Resource(name = "clientVersionService")`, `appDao`, `instanceDao`). The JSON view for the "old" controller comes from `spring/spring-mvc.xml` (`PathExtensionContentNegotiationStrategy` maps `.json` → `MappingJackson2JsonView`).

## Dependencies
- Uses: `com.sohu.cache.client.service.AppClientService`, `DealClientReportService`, `ClientVersionService`, `com.sohu.cache.client.command.AppClientParams`, `com.sohu.cache.client.AppClientReportModel`, `com.sohu.cache.dao.AppDao`/`InstanceDao`, `com.sohu.cache.constant.ClientStatusEnum`, `com.sohu.cache.util` (`ConstUtils`, `JsonUtil`, `StringUtil`, `ObjectConvert`), `com.sohu.cache.web.util.IpUtil`.
- Used by: the SDK over HTTP only; nothing in the codebase calls these controllers.

## Notes
- `/cachecloud/client/reportData.json` does nothing (`return;`) — the v0 report endpoint is a placeholder; only the `/v1/...` endpoints ingest data.
- `RedisClientOldController.handleRedisApp` has an `isCheckAppKey` branch (compares the `appKey` query param with `AppDesc.appKey`) that is never enabled (always `false`). Its `addPkey` only runs for `clientVersion.startsWith("1.7")` and would throw an NPE on a missing `clientVersion` param.
- The `Model` parameter on `RedisClientController`'s sentinel/standalone methods is unused.
- `clientIpFilter` only drops reports with a blank `clientIp`; a `todo` marks it as the extension point for custom IP filtering.
