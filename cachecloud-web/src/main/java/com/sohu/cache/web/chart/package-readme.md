# `com.sohu.cache.web.chart`

Module: `cachecloud-web` · Parent package for Highcharts-related models.

## Purpose
Groups the two small packages that shape monitoring statistics into what the Highcharts front-end expects: string constants for Highcharts option keys (`com.sohu.cache.web.chart.key`) and the chart-option / point classes built with them (`com.sohu.cache.web.chart.model`). The directory holds no classes of its own.

## Sub-packages
| Package | Role |
|---|---|
| `com.sohu.cache.web.chart.key` | `ChartKeysUtil`: nested enums giving the Highcharts option-key strings (`renderTo`, `categories`, `step`, `plotLines`, ...). |
| `com.sohu.cache.web.chart.model` | `ChartEntity`/`SplineChartEntity`/`AreaChartEntity` (map-based Highcharts option objects) and the `HighchartPoint`/`HighchartDoublePoint`/`SimpleChartData` x/y point DTOs with converters from `AppStats`/`AppCommandStats`/`AppDailyData`. |
