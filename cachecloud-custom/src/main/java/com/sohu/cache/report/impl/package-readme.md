# `com.sohu.cache.report.impl` (cachecloud-custom)

Module: `cachecloud-custom` · default no-op `ReportDataComponent`.

## Purpose
`DefaultReportDataComponent` satisfies `ReportDataComponent` so the web application has a bean to inject when no external reporting pipeline is configured. Every method has an empty body marked `//todo`; nothing is logged and nothing is thrown.

## Key classes
| Class | Role |
|---|---|
| `DefaultReportDataComponent` | Implements all six `report*(Object msg)` methods with empty bodies. |

## How it's wired
Instantiated with `new` in `com.sohu.cache.DefaultCustomConfiguration` (`@Bean("reportDataComponent") @ConditionalOnMissingBean`). The class itself has no Spring annotations and no fields.

## Dependencies
- Uses: `com.sohu.cache.report.ReportDataComponent`.
- Used by: `com.sohu.cache.DefaultCustomConfiguration` only. `cachecloud-web` classes depend on the interface, not on this class.

## Notes
- Unlike `DefaultEmailComponent`/`DefaultWeChatComponent`, this default does not even log that data was dropped, so with the default in place the report hooks are invisible at runtime.
- There is no `com.sohu.cache.report.impl` package in `cachecloud-web`.
