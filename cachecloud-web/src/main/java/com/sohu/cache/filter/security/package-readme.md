# `com.sohu.cache.filter.security`

Module: `cachecloud-web` · Servlet filter that HTML-escapes incoming request parameters and headers.

## Purpose
Provides the application's XSS protection. Every HTTP request is wrapped so that `getParameter`, `getParameterValues` and `getHeader` return HTML-escaped values (`HtmlUtils.htmlEscape`) no matter which controller handles the request. Touch it to change what is escaped or where the filter sits in the chain.

## Key classes
| Class | Role |
|---|---|
| `XssFilter` | `javax.servlet.Filter` that wraps `HttpServletRequest`s in `XssHttpServletRequestWrapper`; other request types pass through unchanged. |
| `XssHttpServletRequestWrapper` | `HttpServletRequestWrapper` overriding `getParameter`, `getParameterValues`, `getHeader` to apply `HtmlUtils.htmlEscape`. |
| `XssFilterConfig` | `@Configuration` registering `XssFilter` through `FilterRegistrationBean`: name `xssFilter`, URL pattern `/*`, order 1. |

## How it's wired
`XssFilterConfig` is discovered by component scan and registers the filter programmatically (no `@WebFilter`, no XML). `XssFilter` and `XssHttpServletRequestWrapper` are plain objects created by the registration bean, not Spring beans.

## Dependencies
- Uses: `org.springframework.web.util.HtmlUtils`, `javax.servlet`.
- Used by: the servlet container, for every request — it runs before the DispatcherServlet and before the interceptors in `com.sohu.cache.interceptor`.

## Notes
- Only those three accessors are overridden; `getParameterMap`, `getQueryString`, `getInputStream` and request bodies are not escaped.
- Escaping applies to all requests (including JSON APIs and the client report endpoints) and to every header, so any header containing HTML-special characters is modified before controllers see it.
