# `com.sohu.cache.web.chart.model`

Module: `cachecloud-web` · Highcharts option objects and chart point DTOs.

## Purpose
Two families of classes that put monitoring statistics into the shape the Highcharts front-end expects. `ChartEntity` and its subclasses are map-based Highcharts *options* objects (chart/title/xAxis/yAxis/tooltip/legend/series as `LinkedHashMap`s) that a controller puts into the model as `chart`. `SimpleChartData`, `HighchartPoint` and `HighchartDoublePoint` are x/y point DTOs that `AppController` serialises to JSON for the statistics pages. Touch this package when adding a metric series or a chart type.

## Key classes
| Class | Role |
|---|---|
| `ChartEntity` | Abstract base: initialises the seven option maps (`renderTo=container`, title `"请设置图表title"`, empty subtitle/xAxis/yAxis/tooltip/legend/series), offers `putChart/Title/SubTitle/XAxis/YAxis/Tooltip/Legend/Series(key, value)` and `renderTo(String)`; declares abstract `putChartType()`. |
| `SplineChartEntity` | `ChartEntity` with `type=spline` and shared tooltip; `setXAxisCategories(list[, totalLabels, rotation, y])` adds label `step`/`rotation`/`y`/`maxStaggerLines` once the category count reaches `totalLabels` (default 14); `setYAxisTitle`, `setTooltipCrosshairs`, `setTooltipShared`. |
| `AreaChartEntity` | Identical to `SplineChartEntity` except `type=area`. Not referenced anywhere in the repository. |
| `SimpleChartData` | `x`, `y`, `commandName`, `date`; `getFromAppCommandStats(stats, addDay)`, `getFromAppStats(AppStats, statName)` (hits, misses, usedMemory in MB, netInput, netOutput, hitPercent), `getFromAppCommandGroup` (pie charts). |
| `HighchartPoint` | `Long x/y`; `getFromAppCommandStats(stats, currentDate, diffDays)` and `getFromAppStats(stats, statName, currentDate, diffDays)` covering 16 `statName` values (hits, misses, usedMemory/usedMemoryRss/usedDisk in MB, netInput/netOutput, connectedClient, objectSize, hitPercent, cpuSys/cpuUser/cpuSysChildren/cpuUserChildren, expiredKeys, evictedKeys). Returns `null` when the sample is not on `currentDate`. |
| `HighchartDoublePoint` | `Double y` variant; `getFromAppStats` only for `memFragRatio` (= usedMemoryRss / usedMemory) and `getFromAppDailyDatas` for `avg_hit_ratio`/`min_minute_hit_ratio`/`max_minute_hit_ratio`. |

## How it's wired
Plain POJOs, no Spring annotations. `SplineChartEntity` is created per request in `InstanceController.getCommandStats` (`com.sohu.cache.web.controller`), which sets the title through `ChartKeysUtil.TitleKey.TEXT`, optionally `renderTo(container)`, and appends two series (start date vs end date). The point classes are built in `AppController`'s private `assemble*Json*` helpers and written with `JSONObject.toJSONString(...)`.

## Dependencies
- Uses: `com.sohu.cache.web.chart.key` (option keys); `com.sohu.cache.entity` (`AppStats`, `AppCommandStats`, `AppCommandGroup`, `AppDailyData`); `com.sohu.cache.web.util.DateUtil`; `org.apache.commons.lang.time.DateUtils`.
- Used by: `com.sohu.cache.web.controller` (`AppController`, `InstanceController`).

## Notes
- `collectTime` in the stats tables is a `long` such as `yyyyMMddHHmm` or `yyyyMMddHHmmss`; every converter tries `yyyyMMddHHmm` first and falls back to `yyyyMMddHH`.
- `diffDays`/`addDay` shift the x timestamp by whole days so samples from different days overlap in one chart (comparison views); the `date` string keeps the real time for tooltips.
- `usedMemory`, `usedMemoryRss` and `usedDisk` are divided by 1024 twice (MB); `netInput`/`netOutput` are taken raw.
- `SimpleChartData.getFromAppStats` and `HighchartPoint.getFromAppStats` duplicate each other with a different subset of `statName` keys; an unknown `statName` silently yields `0` in all three point classes.
