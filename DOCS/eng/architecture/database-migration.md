# Database Migration

## Tool
Database schema changes are managed with Flyway.

## Location
Shared application tables live in:

```text
weasel-core/src/main/resources/db/migration
```

Both `weasel-api` and `weasel-batch` depend on `weasel-core`, so the shared migrations are available on each runtime application's classpath.

## Policy
- Put shared domain tables in `weasel-core`.
- Put runtime-only metadata tables in the owning runtime module only when the other runtime should not see them.
- Prefer additive migrations.
- Do not modify an already-applied migration after it has been used by a shared environment.

## Market Data Tables
Market and candle tables should be added as new migrations after the current user-domain migration.
