# `com.sohu.cache.filter`

Module: `cachecloud-web` · Parent package for servlet filters.

## Purpose
Grouping package for servlet-level request filters; it holds no classes itself. The only filter in the application is the XSS filter in its single sub-package, registered with a `FilterRegistrationBean` (there is no `@ServletComponentScan`). A new filter would be added as a sub-package here and registered the same way.

## Sub-packages
| Package | Role |
|---|---|
| `com.sohu.cache.filter.security` | `XssFilter` + `XssHttpServletRequestWrapper` and their `FilterRegistrationBean` (`XssFilterConfig`) — HTML-escapes request parameters and headers. |
