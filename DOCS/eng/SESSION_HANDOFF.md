# SESSION_HANDOFF

## Current State

- `weasel-api`, `weasel-batch`, and `weasel-core` use Kotlin 2.3.21, Spring Boot 4.1.2, JDK 25, and the Gradle Kotlin DSL.
- The API owns authentication, accounts, chat, chart search, market reads, community, and trading journals. Batch owns daily Binance ingestion, derived candles, search features, and historical gap recovery.
- The Kotlin migration preserves API contracts, executable JAR names, production environment variables, and Flyway SQL. CI and the Docker runtime also use Java 25.
- Develop PRs run small tests; main release PRs run small and medium tests with PostgreSQL and Redis. See the [testing strategy](architecture/testing.md) for execution requirements.

## Remaining Checks

- Complete PR tests and review for the final integration commit. Production release requires a separate main release PR and the user's merge.
- A successful source workflow does not establish central deployment completion. Check API Blue/Green activation, Batch image selection, production feature smoke tests, and the next scheduled batch separately.
- Real PortOne integration remains pending business registration, channel contracting, and actual credentials.
- Validate search quality and the external search engine from image input through results in a prepared environment.

## Implementation Contracts

- [Module structure](architecture/module-structure.md)
- [Batch ingestion and recovery](batch/binance-market-data-ingestion.md)
- [Search handoff](search/SESSION_HANDOFF.md)
- [Central deployment (Korean)](../ko/deploy/CENTRAL_DEPLOYMENT_ko.md)
- [Production release process (Korean)](../ko/deploy/RELEASE_PROCESS_ko.md)
