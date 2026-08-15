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
- If pre-installation consolidation is exceptionally required, preserve the physical schema and verify a
  schema-history backup, clean-database migration, Flyway `repair`, and `validate` before changing history.

## Current Shared Migrations

```text
V1__create_user_domain_tables.sql
V2__create_market_data_tables.sql
V3__create_chat_tables.sql
V4__create_chart_search_tables.sql
V5__create_payment_tables.sql
V6__create_payment_refund_tables.sql
...
V17__create_market_symbol_observation_catalog.sql
V18__add_market_data_file_ingestion_lease.sql
V19__create_daily_market_data_pipeline.sql
V20__drop_redundant_kline_candle_lookup_index.sql
```

`V1` creates the user account, credit, and identity verification tables.
`V2` creates the market symbol, kline interval, market data file, and kline candle tables.
`V3` creates chat thread, message, and attachment tables.
`V4` creates chart search request, result set, and window feature tables.
`V5` creates payment product, transaction, agreement, credit lot, webhook event, billing key, and subscription tables.
`V6` creates payment refund tables.

The Binance daily automation schema is grouped into three cohesive migrations:

- `V17`: provider observations, distinct missing-day counters, and symbol status history
- `V18`: `market_data_file` ingestion claim, lease, and retry state
- `V19`: the date coordinator, per-symbol pipeline runs, and expected-file manifest
- `V20`: removal of `idx_kline_candle_lookup`, which duplicated the candle primary-key index

The local database contained successful V20-V26 records from before consolidation. Because this is a
pre-release project using one development database, on 2026-08-15 its schema and `flyway_schema_history`
were backed up, V17-V19 were repaired, and the seven obsolete V20-V26 history rows were removed. Candle
and application data and the physical schema were not changed. After aligning the local and clean databases
at V19, the new V20 removes only the candle lookup index duplicated by the primary key. Candle rows and the
primary key remain unchanged.

Future schema changes should be added as new `V21+` migrations instead of editing existing migrations.
