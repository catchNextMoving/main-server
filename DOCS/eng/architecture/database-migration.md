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
V21__add_daily_pipeline_retry_exhaustion.sql
V22__harden_daily_batch_admin_and_retry_policy.sql
V23__harden_daily_market_data_observability.sql
V24__backfill_daily_source_candle_counts.sql
V25__create_daily_batch_execution_audit.sql
V26__create_daily_symbol_lifecycle_observability.sql
...
V37__allow_market_data_source_gap_warnings.sql
V38__add_chart_search_account_tier.sql
```

`V1` creates the user account, credit, and identity verification tables.
`V2` creates the market symbol, kline interval, market data file, and kline candle tables.
`V3` creates chat thread, message, and attachment tables.
`V4` creates chart search request, result set, and window feature tables.
`V5` creates payment product, transaction, agreement, credit lot, webhook event, billing key, and subscription tables.
`V6` creates payment refund tables.

The foundational Binance daily automation schema is grouped into V17-V19. Later changes use forward migrations:

- `V17`: provider observations, distinct missing-day counters, and symbol status history
- `V18`: `market_data_file` ingestion claim, lease, and retry state
- `V19`: the date coordinator, per-symbol pipeline runs, and expected-file manifest
- `V20`: removal of `idx_kline_candle_lookup`, which duplicated the candle primary-key index
- `V21`: pipeline retry exhaustion and the three-warning/six-`STALE` source policy
- `V22`: per-run pipeline failure limits and administrator-query indexes
- `V23`: final observability schema for source-check errors, identical-row warnings, and source-candle throughput
- `V24`: backfill of existing date and symbol run source-candle totals from imported files
- `V25`: final Spring Batch execution and target snapshot audit model, including removal of legacy date-run execution state
- `V26`: final current-symbol and UTC target-day lifecycle event observability model

The local database contained successful V20-V26 records from before consolidation. Because this is a
pre-release project using one development database, on 2026-08-15 its schema and `flyway_schema_history`
were backed up, V17-V19 were repaired, and the seven obsolete V20-V26 history rows were removed. Candle
and application data and the physical schema were not changed. After aligning the local and clean databases
at V19, the new V20 removes only the candle lookup index duplicated by the primary key. Candle rows and the
primary key remain unchanged.

V38 is the search account-tier migration. It stores the account tier at search admission in `chart_search_request.account_tier`.
Existing searches and inserts from older servers default to `FREE`; only `FREE` / `PAID` are allowed.
The shared schema includes migrations through V53. V40 is the search-engine registry, V41 is the additive Binance USD-M trading-journal schema, and V42 adds the partial unique index that permits one active journal sync per user connection. The journal migrations use only the existing `user_account`, `market_symbol`, and `kline_candle` boundary and have no foreign-key or runtime dependency on search feature, embedding, or sidecar objects. Never edit applied migrations.

V52 adds the empty V2 price sidecar/function and 56 preparation units for Python's supported 12–144 lengths. Historical copy and HNSW creation are separate operator jobs with database write/ownership privileges, not application startup work. See [Search V2 Operations](../search/search-v2-operations.md) for ordering, grants and adoption of existing experimental data.

V53 creates storage counts and UTC daily trade/financial summaries, backfills existing sources and maintains them with statement-level triggers. Initial backfill locks source writes, so apply it without active sync workers. The API reads these aggregates for storage counts and closed-trade statistics; existing financial totals and cumulative-series queries continue reading original sources.

For a development database that already applied experimental `V52__add_trading_journal_read_aggregates.sql`, first back up history/schema and verify the SQL checksum and existing aggregate objects against V53. Align only that history entry's version and filename to V53; do not rerun the aggregate SQL or replace its checksum with the V2 checksum. Apply the missing V52 with a one-time `outOfOrder=true`, then validate with default Flyway settings. This reconciliation is only for that experimental development history; a fresh database applies V52 followed by V53 normally.
