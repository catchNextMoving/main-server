# Binance Market Data Ingestion

## Purpose
Collect historical Binance chart data from public ZIP files, normalize it, and store it for chart similarity search.

## Runtime Owner
The ingestion pipeline belongs to `weasel-batch`.

## Shared Data Owner
Market symbols, import file records, and candle entities belong to `weasel-core` when they are queried by both API and batch.

## Initial Flow
1. Decide target market type, symbol, interval, and period.
2. Build the Binance public data ZIP URL.
3. Record or update the source file row as discovered.
4. Download the ZIP file to file storage.
5. Validate checksum when available.
6. Extract the CSV.
7. Parse rows into a staging representation.
8. Insert or upsert candles into the normalized candle table.
9. Mark the source file row as imported or failed.

## Batch Policy
- Use Spring Batch for job and step orchestration.
- Prefer JDBC batch writing for large candle inserts.
- Avoid per-row JPA writes for historical candle ingestion.
- Make imports idempotent by using a unique key on exchange, market type, symbol, interval, and open time.
- Keep downloaded ZIP files outside the database. Store only source URL, storage path, checksum, status, and row count in the database.

## Failure Handling
- Failed files should be retryable without duplicating candle rows.
- Import status and error message should be recorded per source file.
- A partially imported file should be detectable and recoverable.
