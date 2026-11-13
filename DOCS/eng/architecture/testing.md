# Backend Test Strategy

## Categories

The backend uses three test sizes based on runtime dependencies, not class names.

| Size | JUnit classification | Dependencies |
|---|---|---|
| Small | No `medium` or `large` tag | No Spring context, database, Redis, Docker, or externally running server |
| Medium | `@Tag("medium")` | Spring context and/or real PostgreSQL, Redis, Flyway, JDBC, or JPA infrastructure |
| Large | `@Tag("large")` | Live external server, deployed environment, or smoke/E2E flow |

A process-local HTTP stub is allowed in a small test because it does not depend on an externally managed resource.
Mocking `DataSource`, `JdbcTemplate`, or `StringRedisTemplate` also remains small. The classification check fails
when a Spring test annotation, direct Flyway/database connection, or live-test marker is added without an explicit
medium or large tag.

Current medium coverage consists of the API Spring Boot repository/concurrency/context tests, the API Flyway
migration test, the Spring MVC security slice and standalone MockMvc controller contract tests, and the Batch
Spring Boot infrastructure test. Large tests cover the live daily pipeline, daily-pipeline benchmarking,
stored feature-baseline comparison, and delivery of locally supplied chart-image fixtures. They require
their explicit environment flags or fixture paths.

## Gradle Tasks

Production-profile security and JSON logging contracts run in a separate JVM through
`:weasel-api:productionMonitoringTest`, because logging configuration is process-global. Both `mediumTest`
and `test` include this task automatically.

```text
./gradlew smallTest
./gradlew mediumTest
./gradlew largeTest
./gradlew test
./gradlew verifyTestClassification
```

- `smallTest` runs the untagged default set and excludes `medium` and `large`. It must run without Docker or
  infrastructure environment variables.
- `mediumTest` runs only `medium` tests. PostgreSQL and Redis must already be available and their test connection
  variables must be configured.
- `largeTest` runs only `large` tests. Large tests remain opt-in; the current smoke test also requires
  `WEASEL_LIVE_SMOKE=true`, a prepared local account, and live Binance access.
- `test` preserves the complete historical Gradle contract: it selects every category. Environment-gated large
  tests may be skipped when their explicit opt-in is absent, while medium tests still require infrastructure.
- `verifyTestClassification` is a static guard against silently placing Spring/infrastructure/live tests in the
  small suite. Every test task depends on it.

The API maps `TEST_DB_*` first and then root `.env` `DB_LOCAL_*` values into every test task. Batch tests receive
the corresponding `DB_LOCAL_*` values. Explicit CI variables take precedence.

## Infrastructure Lifecycle

Testcontainers is intentionally not used at present. Main PR CI starts one `pgvector/pgvector:pg18` and one
`redis:8.2-alpine` service for the job, and all medium tests reuse them and the Spring test context cache.
Adding class-scoped containers would increase startup cost and split configuration between two infrastructure
models. Reconsider Testcontainers if isolated parallel jobs or developer-managed infrastructure becomes the
larger maintenance burden; any adoption must use suite/JVM-scoped shared containers rather than per-test startup.

## CI Policy

- PR to `develop`: `smallTest` only; no service containers.
- PR to `main`: `smallTest mediumTest`; shared PostgreSQL and Redis services.
- Large tests: manual, scheduled, or post-deployment execution in a prepared live environment.

The develop workflow relies on its GitHub Actions check without creating a duplicate commit status. The main
workflow records `ci/pull-request-test/main`, which becomes `success` only when the combined small and medium
Gradle step succeeds. The post-merge release workflow continues to require that exact status and does not repeat
the tests.
