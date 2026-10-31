# Local Search V2 Sidecar

## Goal

This document covers the V2 implementation used only on `local` and `experiment/*`. The deployable [Search Engine Platform](search-engine-platform.md) owns registry and request routing; V2 tables, backfill, indexes, and scoring remain local-only.

## Request Contract

- The default search pipeline is `v1`.
- Only ADMIN users may send `contentJson.searchPreferences.searchEngineVersion` as `v1` or `v2`.
- Regular users omit the field. An explicit value from a regular user returns `403 CHAT_SEARCH_ENGINE_VERSION_FORBIDDEN`.
- V2 returns `409 CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE` until all 68 sidecar units are `ACTIVE`.
- The accepted value is stored in `chart_search_request.search_engine_id` and sent unchanged as top-level `search_pipeline_version` to both `/input-pattern` and `/results`.
- `GET /api/v1/chart-search/engine-versions` returns V1 to regular users and V1/V2 plus `selectable` state to ADMIN users.

## Storage and Lifecycle

`db/local-migration/V1__create_search_v2_price_sidecar.sql` does not alter or rewrite rows in `chart_window_feature_fixed_*`. It creates only empty structures:

- `chart_window_price_feature_v2_{12..240}` with source keys, filters, and the price vector
- 68 interval leaves in total
- `search_engine_artifact_build` rows with `engine_id=v2` and `artifact_key=price-v1`
- `chart_window_price_embedding_v2(vector)` for projecting the normalized close channel

The local migration uses `flyway_local_schema_history`, separate from deployable `flyway_schema_history`. It baselines the already populated shared schema at local version `0`, then applies local V1. Historical copy and HNSW construction never run inside Flyway. New fixed-window feature writes upsert/delete the source and sidecar in the same transaction. Historical rows are copied one market symbol at a time and resume from the JSON checkpoint.

```text
PENDING -> COPYING -> COPIED -> INDEXING -> VALIDATING -> READY -> ACTIVE
                failure or interruption -> FAILED -> rerun the same command
ACTIVE -> READY  (emergency deactivation)
```

V2 is selectable only when all 68 units are `ACTIVE`. `READY` means data and indexes are validated but traffic is not enabled.

## Operator Commands

Run the local migration first, then execute the long operations separately:

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=migrate"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=status"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=backfill"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=index"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=status"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=activate"
```

`index` creates each leaf HNSW index concurrently and compares source and sidecar row counts before marking the unit `READY`. `activate` fails unless every unit is ready or already active.

Emergency disable keeps the artifact intact while preventing new V2 selections:

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=deactivate"
```

Requests already persisted with `search_engine_id=v2` are not silently changed to V1.

## Branch policy

- Keep this implementation and `db/local-migration` on `local` or `experiment/search-v2*` only.
- Sync `develop` into `local`; never merge `local` wholesale into `develop`.
- If V2 is approved, create `feature/promote-search-v2` from `develop` and move only reviewed code and migrations.

## Version Defaults

| Policy | V1 | V2 |
| --- | --- | --- |
| candidate vector | existing four-channel `embedding` | sidecar `price_embedding` |
| initial window size | preserves the existing explicit value | automatic selection |
| price/body/wick/volume/volatility | `.30/.30/.20/.15/.05` | `.50/.07/.07/.30/.06` |

Explicit rerank weights, including zeroes, remain authoritative in both versions.

### Rerank default ownership

For local V2, Spring omits `rerank_weights` when the user did not supply weights. For partial overrides it sends only supplied fields, including explicit zeroes. The search engine fills missing fields with price_shape=0.50, volume_pattern=0.30, candle_shape=0.07, wick=0.07, volatility=0.06, then returns the actual effective options and hash. Spring persists and reuses that checkpoint unchanged for results and retries; it does not resolve V2 defaults again. V1 retains its existing defaults, including missing fields in partial overrides. This local-only change must not be merged into deployable branches as part of a local sync.
