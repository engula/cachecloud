# `com.sohu.cache.swagger`

Module: `cachecloud-web` · Optional springfox Swagger documentation for the REST controllers.

## Purpose
Contains the only Swagger configuration: a `Docket` documenting every handler under `com.sohu.cache.web.controller`. It is off unless `springfox.documentation.enabled=true`, so a default build serves no API docs. Touch it to change the API metadata or restrict which controllers are documented.

## Key classes
| Class | Role |
|---|---|
| `Swagger2` | `@Configuration` + `@EnableSwagger2`, conditional on `springfox.documentation.enabled=true`. Defines `Docket createRestApi()` (`DocumentationType.SWAGGER_2`, base package `com.sohu.cache.web.controller`, all paths, title "CacheCloud项目 RESTful APIs", version "3.0"). |

## How it's wired
Component-scanned `@Configuration` guarded by `@ConditionalOnProperty`. No `application*.yml` in the module sets `springfox.documentation.enabled`, so the bean is inactive in every shipped profile; it can only be enabled through external configuration.

## Dependencies
- Uses: `io.springfox:springfox-swagger2` and `springfox-swagger-ui` 2.9.2 (`cachecloud-web/pom.xml`); the UI artifact is on the classpath whenever the docs are enabled.
- Used by: springfox itself when enabled; nothing else in the code references `Swagger2`.

## Notes
- The root `pom.xml` carries a `swagger-starter.version` (`1.0.3-SNAPSHOT`) property that no dependency uses; the actual artifacts are pinned via `springfox-swagger2.version`/`swagger-ui.version` (2.9.2).
