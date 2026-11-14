# Module Structure

Backend sources and tests use Kotlin 2.3.21, Spring Boot 4.1.2, JDK 25, and the Gradle Kotlin DSL. Sources live in `src/main/kotlin` and tests in `src/test/kotlin`. The Spring and JPA compiler plugins support proxies and entity constructors; the Jackson Kotlin module supports JSON constructor binding.

## Purpose
The backend is split into separate runtime applications and a shared core module.

## Modules
- `weasel-api`
  - Spring Boot API server.
  - Owns REST controllers, security configuration, OAuth login flow, request/response DTOs, and user-facing application services.
- `weasel-batch`
  - Spring Boot batch server.
  - Owns scheduled or manually triggered ingestion jobs, Binance data download, ZIP/CSV processing, and batch orchestration.
- `weasel-core`
  - Shared domain and persistence module.
  - Owns JPA entities, repositories, common domain services, enums, and Flyway migrations shared by API and batch.

## Dependency Direction
```text
weasel-api   -> weasel-core
weasel-batch -> weasel-core
```

`weasel-core` must not depend on `weasel-api` or `weasel-batch`.

## Runtime Applications
There are two executable backend applications:

- API server: `wcwdfu.weasel.WeaselApplication`
- Batch server: `wcwdfu.weasel.batch.WeaselBatchApplication`

## Current Build Verification
Use `assemble -x test` when only module wiring and packaging need to be verified.

```text
./gradlew assemble -x test
```

Use `smallTest` for Docker-free verification, `mediumTest` for Spring and real infrastructure integration, and
`largeTest` for opt-in live smoke/E2E checks. `test` remains the complete suite selector. The detailed dependency
rules and CI contract are documented in [Backend Test Strategy](testing.md).
