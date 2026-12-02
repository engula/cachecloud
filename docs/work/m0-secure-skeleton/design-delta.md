# Design delta — m0-secure-skeleton

**Baseline:** matches adaptor detailed design §2.2, §3.2–3.5, §4, §5.2, §8–11 and plan §4–6, §8–9.

## Changes
- None vs. design architecture; minor operational clarifications:
  - `HmacAuthFilter` bypass list includes `/swagger-resources/**` (and `/csrf`) in addition to `/v2/api-docs`, `/swagger-ui.html`, `/webjars/**`, `/actuator/**`, `/error` so Springfox 2.9.2 Swagger UI loads cleanly (never covering `/v1/**`).
  - `docker/docker-compose.yml` parameterizes host ports (`${CPA_MYSQL_PORT:-3306}`, `${CPA_REDIS_PORT:-6379}`) and bridge subnet (`${CPA_DOCKER_SUBNET:-172.28.0.0/24}`) with design defaults intact.
  - `GlobalExceptionHandler` handles `ProviderException` starting in M1.1 when the `provider` package is created.

## Risks & security notes
- Security-relevant: AES-256-GCM IV uniqueness, constant-time HMAC signature compare (`MessageDigest.isEqual`), per-client nonce cache keying (`accessKey:nonce`), timestamp checked before nonce, body size cap 1 MiB (413), no secret logging in `StartupValidator`/`ClientKey.toString`/`logback`.
- No Maven resource filtering in `cloud-provider-adaptor/pom.xml`.
- Java 8 API only; verified on JDK 11 locally (target 1.8).

## Docs to update
- [x] `cloud-provider-adaptor/README.md` (with `dependency:tree`)
- [x] `package-readme.md` for `cloud`, `common`, `config`, `crypto`, `security`
- [x] `AGENTS.md` (module entry, ports 8081/8889, tests enabled only in `cloud-provider-adaptor`)
