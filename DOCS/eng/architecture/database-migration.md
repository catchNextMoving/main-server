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

## Current Shared Migrations

```text
V1__create_user_domain_tables.sql
V2__create_market_data_tables.sql
V3__create_chat_tables.sql
V4__create_chart_search_tables.sql
V5__create_payment_tables.sql
V6__create_payment_refund_tables.sql
```

`V1` creates the user account, credit, and identity verification tables.
`V2` creates the market symbol, kline interval, market data file, and kline candle tables.
`V3` creates chat thread, message, and attachment tables.
`V4` creates chart search request, result set, and window feature tables.
`V5` creates payment product, transaction, agreement, credit lot, webhook event, billing key, and subscription tables.
`V6` creates payment refund tables.

Future schema changes should be added as new `V7+` migrations instead of editing the existing applied migrations.
