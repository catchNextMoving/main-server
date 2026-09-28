# Search Engine Platform

The deployable platform selects a search engine per request without embedding any experimental engine implementation in `develop` or `main`.

## Contract

- A request without `contentJson.searchPreferences.searchEngineVersion` uses the enabled default engine.
- Only ADMIN users may select a non-default engine.
- The accepted engine id is persisted in `chart_search_request.search_engine_id` and is sent unchanged as `search_pipeline_version` to both Python stages. The wire name remains for compatibility; its value is an extensible engine id.
- `GET /api/v1/chart-search/engine-versions` is registry-driven. It exposes the default engine to every user and administrator-selectable engines to ADMIN users.
- A registered engine is selectable only when it is enabled and its required artifact count is satisfied by `ACTIVE` artifacts.
- A request is never silently rerouted after admission.

`search_engine_definition` owns identity and selection policy. `search_engine_artifact_build` owns only generic lifecycle state. Engine-specific tables, vector dimensions, partitions, backfills, indexes, and scoring policy do not belong to this migration.

## Branch boundary

- `develop -> main` contains this registry, routing contract, ADMIN catalog, and generic artifact lifecycle.
- `local` is the integration stream for local-only engines.
- `experiment/*` branches start from and merge into `local`.
- Sync `develop` into `local`; never merge `local` wholesale into `develop`.
- Promote an approved engine through a new branch from `develop`, selecting only its reviewed implementation and migration.

Local experiment migrations use a separate location and `flyway_local_schema_history`. Their version numbers therefore cannot block or collide with deployable Flyway migrations.

Not every engine needs a physical sidecar. Scoring-only engines may reuse an artifact. Engines with different embeddings, ANN indexes, or storage shapes should own separate artifacts and register their readiness through the generic lifecycle table.
