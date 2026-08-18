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
V23__separate_daily_source_check_errors.sql
V24__record_market_data_file_ingestion_warnings.sql
V25__add_daily_batch_execution_history.sql
V26__add_daily_source_candle_row_counts.sql
V27__backfill_daily_source_candle_row_counts.sql
V28__add_daily_target_execution_timing.sql
V29__expand_daily_batch_execution_contract.sql
V30__index_current_symbol_lifecycle.sql
V31__add_daily_symbol_lifecycle_events.sql
V32__harden_daily_batch_admin_model.sql
V33__enforce_daily_batch_execution_snapshot_integrity.sql
V34__persist_daily_batch_target_plan_completion.sql
V35__index_global_daily_symbol_lifecycle_events.sql
V36__remove_legacy_daily_run_pipeline_state.sql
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
- `V23`: separation of HTTP source-check errors from confirmed source absence
- `V24`: identical-row deduplication counts and ingestion warnings
- `V25`: separation of actual Spring Batch executions and their planned target dates
- `V26-V27`: source-candle row counts and backfill for existing runs
- `V28-V29`: migration of UTC target timing responsibility to execution target snapshots
- `V30`: indexes for current symbol lifecycle queries
- `V31`: UTC target-day `NEW` and `UNSUPPORTED_COMPLETED` events
- `V32`: execution leases and enum constraints, removal of duplicate run timing, and query-aligned indexes
- `V33`: execution-target timing integrity and target-day-safe run references
- `V34`: persisted completion of initial target planning and snapshot reuse on restart
- `V35`: newest-first and event-type indexes for all-date symbol lifecycle event queries
- `V36`: removal of unused date-run pipeline tokens, leases, attempts, and stage timestamps now owned by symbol runs

The local database contained successful V20-V26 records from before consolidation. Because this is a
pre-release project using one development database, on 2026-08-15 its schema and `flyway_schema_history`
were backed up, V17-V19 were repaired, and the seven obsolete V20-V26 history rows were removed. Candle
and application data and the physical schema were not changed. After aligning the local and clean databases
at V19, the new V20 removes only the candle lookup index duplicated by the primary key. Candle rows and the
primary key remain unchanged.

Future schema changes must use the next version after the current latest migration instead of editing an applied migration.
