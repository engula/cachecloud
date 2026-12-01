# `com.sohu.cache.web.chart.key`

Module: `cachecloud-web` · Highcharts option-key constants.

## Purpose
`ChartKeysUtil` is a holder for eight nested enums whose constants map a Java identifier to the literal property name used in a Highcharts options object (`renderTo`, `categories`, `plotLines`, `crosshairs`, `verticalAlign`, ...). It exists so that `com.sohu.cache.web.chart.model.ChartEntity` and its subclasses can build chart options as plain `LinkedHashMap<String, Object>` without scattering string literals. Touch it only when a chart needs a Highcharts option that is not yet listed.

## Key classes
| Class | Role |
|---|---|
| `ChartKeysUtil` | Utility class with nested enums `ChartKey`, `TitleKey`, `SubTitleKey`, `XAxisKey`, `YAxisKey`, `TooltipKey`, `LegendKey`, `SeriesKey`; each constant carries a `getKey()`. |

## How it's wired
Plain static holder, no Spring involvement. Referenced from `com.sohu.cache.web.chart.model` and, for `TitleKey.TEXT`, from `InstanceController` in `com.sohu.cache.web.controller`.

## Dependencies
- Uses: nothing (JDK only).
- Used by: `com.sohu.cache.web.chart.model` (`ChartEntity`, `AreaChartEntity`, `SplineChartEntity`); `com.sohu.cache.web.controller.InstanceController`.

## Notes
- Only 14 of the constants are read anywhere: `ChartKey.RENDER_TO`/`TYPE`, `TitleKey.TEXT`, `XAxisKey.CATEGORIES`/`LABELS`/`LABELS_STEP`/`LABELS_ROTATION`/`LABELS_Y`/`MAX_STAGGER_LINES`, `YAxisKey.TITLE`/`TITLE_TEXT`, `TooltipKey.SHARED`/`CROSSHAIRS`. `SubTitleKey`, `LegendKey`, `SeriesKey`, the four `YAxisKey.PLOTLINES*` keys and `TooltipKey.VALUESUFFIX` are defined but unused.
