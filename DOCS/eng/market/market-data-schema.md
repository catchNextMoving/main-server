# Market Data Schema

## Purpose
Define the core tables for historical market data ingestion and chart similarity search.

## Tables
- `market_symbol`
  - Exchange symbol metadata.
  - Unique by exchange, market type, and symbol.
- `market_data_file`
  - Source ZIP file discovery, download, and import status.
  - Tracks source URL, checksum, local or object storage path, status, row count, and error message.
- `kline_candle`
  - Normalized OHLCV candle data.
  - Unique by exchange, market type, symbol, interval, and open time.

## Storage Policy
- Store normalized candle data in PostgreSQL first.
- Do not store ZIP blobs in PostgreSQL.
- Consider time-based partitioning when candle volume becomes large.

## Ownership
These tables should be represented in `weasel-core` because both API and batch need to access the same market data model.
