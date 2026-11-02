# Search V2 schema and operator preparation

This is the release-preparation contract, not evidence that production has been migrated or enabled. Engine admission and checkpoints follow [Search Engine Platform](search-engine-platform.md). V1 remains the default until a separate traffic-switch step.

## Ownership and supported scope

Flyway V52 creates the empty price projection function, seven `chart_window_price_feature_v2_{12,24,48,72,96,120,144}` parents, 56 interval leaves, and `price-v1` build units. These are the lengths supported by the current Python engine. The eight intervals are `5m,15m,30m,1h,4h,1d,3d,1w`; existing short-interval corpus restrictions still apply. V1 extended lengths 168–240 continue to be written to fixed feature tables without requiring V2 tables.

V52 performs no historical feature copy, HNSW build or traffic activation. It preserves existing compatible experimental tables/data and checkpoints. The 12 legacy units for unsupported lengths are retired without dropping their tables. The legacy SQL is a test-only fixture under `operations/search_v2/fixtures`; neither it nor the old Spring command runner is included as a deployable migration. Never edit applied migrations or repair either Flyway history merely to promote V2. An incompatible existing sidecar or partition fails migration rather than silently replacing it.

The normal batch writer maintains fixed rows and supported V2 rows in the same transaction. It locks/deletes fixed rows first, then sidecar rows, matching the operator's source-row locking order. Deploy V52 before this writer; deploy this writer before starting online backfill. Keep existing fixed-feature HNSW indexes: V2 retrieves both price and four-channel lanes.

## Accounts and execution boundary

The Flyway role creates schema objects. A separately invoked operator process performs historical DML and concurrent index creation on the intended production database. The application search reader must retain read-only access. No account names, hosts, passwords or grants are hardcoded in V52 or the operator.

| Role/action | Required access |
| --- | --- |
| Migration | Existing Flyway DDL rights and ownership compatible with table/function creation |
| Normal batch | SELECT/INSERT/UPDATE/DELETE on supported sidecar parents, source access and function EXECUTE |
| Operator backfill | Source SELECT plus row-locking privilege, target INSERT/UPDATE, build-state SELECT/UPDATE, function EXECUTE and schema USAGE |
| Operator index | Ownership of target leaves or usable membership in their owning role; relevant schema rights; ANALYZE/MAINTAIN rights |
| Operator activation | SELECT/UPDATE on the engine registry and artifact states, plus index catalog visibility |
| Search reader | Schema USAGE and SELECT on the new sidecar parents, existing fixed features/catalog/candles |

An OS/SSH login and a database role are different identities. Normal DML grants alone do not confer index ownership. Review existing grants/default privileges after migration; do not make the reader a writer or silently broaden application privileges. PostgreSQL ownership and concurrent-build requirements are documented in [CREATE INDEX](https://www.postgresql.org/docs/18/sql-createindex.html).

## Operator installation and credentials

Use the reviewed release's `operations/search_v2/manage.py` with Python and the pinned `requirements.txt` in that directory. Run it from an operator-managed environment on the on-prem host or an approved one-shot container. The on-prem operator chooses the existing network, secret mount, and invocation mechanism; do not use `bootRun` or a local default profile against production. The script is not part of normal Spring startup, runs no Flyway migration. Its explicit `activate --all --execute` command checks every validated unit and index before atomically activating V2 and selecting it as default.

libpq `PGHOST`, `PGPORT`, `PGUSER`, `PGDATABASE` and preferably a protected `PGPASSFILE` supply connection settings. Do not put passwords in arguments, shell history, reports or pasted environment files. `--database` explicitly chooses the reviewed database name; `--schema` defaults to `public` and must match the migration schema.

```bash
python operations/search_v2/manage.py preflight --database "$PGDATABASE"
python operations/search_v2/manage.py status --database "$PGDATABASE"
```

Both commands use read-only transactions. Preflight reports versions, table owners, privilege flags, estimated row counts and relation bytes, without full-table counts. Independently check host free disk, WAL/replica capacity, jobs/locks, catalog normalization and actual image digests. A healthy Python readiness response only verifies DB/Redis connectivity, not V2 readiness.

## Preparation sequence

This rollout assumes no live users and permits service downtime. No new V2 admission gate, zero-downtime transition or in-flight-request drain mechanism is required. The operator can stop API/search services as needed and temporarily stop scheduled batch jobs while preparing the database. The existing deployment script's socket check is an invocation prerequisite to satisfy through service startup order, not a reason to build a new gate.

1. Stop scheduled batch jobs before merging the main release PR that automatically deploys V52, and finish or stop any conflicting feature job. Stop API/search services if needed; service continuity and preservation of active user requests are not rollout requirements. Confirm the target database, disk and operator permissions.
2. Deploy V52 through the existing Flyway flow and deploy the new API/batch/search code. Verify all 56 units and reader/batch grants. Leave scheduled batch jobs stopped while copying and indexing; no concurrent writer is needed for this rollout.
3. Prepare one representative leaf first. The commands below target 12/1h; the operator chooses representative production targets and limits.

```bash
python operations/search_v2/manage.py backfill --database "$PGDATABASE" --window-size 12 --interval 1h --execute --batch-size 1000 --max-batches 20
python operations/search_v2/manage.py index --database "$PGDATABASE" --window-size 12 --interval 1h --execute --statement-timeout-seconds 3600
python operations/search_v2/manage.py validate --database "$PGDATABASE" --window-size 12 --interval 1h --execute --statement-timeout-seconds 600
```

Backfill returns 75 while bounded work remains; rerun the same command until `COPIED`/exit 0. Do not run `index` after a partial copy. Once a representative leaf is measured, `--all` can replace both target flags to process all 56 units serially. Long commands must run under the on-prem host's established durable job/session mechanism, with logs and exit codes retained. Tune limits from observations, not assumed production throughput.

The lifecycle is `PENDING -> COPYING -> COPIED -> INDEXING -> VALIDATING -> READY`. Every mutating command requires `--execute`, explicit target selection, and a shared database advisory lock. Checkpoints commit with each bounded copy transaction, keyed by market symbol, start time and feature version. Copy uses source row locks and does not overwrite a newer sidecar source timestamp. Stop on SQL deadlock/timeout and rerun from the committed checkpoint after resolving contention. Copied counts are cumulative writes, not a substitute for current source/target counts.

`index` issues one `CREATE INDEX CONCURRENTLY` per leaf with autocommit, outside a transaction block, then analyzes the leaf and parent. It also verifies the table, access method, vector column and L2 operator class of an existing named index. Validation uses a consistent snapshot to check counts, missing/extra keys, vectors, metadata and source timestamps; only an index-valid unit with matching data becomes `READY`. Validation can be expensive; schedule it and bound its statement timeout.

4. Verify all units are `READY`, check representative V2 queries, then run the explicit activation command below after the V2-capable Python/API images have been deployed. Start the services, run a member/guest search check, and restart scheduled batch jobs. Only the explicit activation command changes the default engine and marks units ACTIVE; migration, backfill, index and validate do not.

```bash
python operations/search_v2/manage.py activate --database "$PGDATABASE" --all --execute
```

## Failure and recovery

- Exit 1 means failure; the tool prints a bounded error code or SQLSTATE and retains the last committed checkpoint. It does not print raw database errors or secrets. Exit 75 means a copy budget was reached; inspect status before resuming.
- An invalid expected HNSW index is not silently removed. Review it and explicitly rerun `index --repair-invalid-index` only for the operator-owned invalid index. An incompatible definition is refused even with that flag. The tool never drops a valid index for repair.
- If validation reports stale/missing rows, stop V2 activation, verify the synchronized writer and rerun backfill with `--restart` after reviewing source state. This replays from the beginning without truncating target data. Extra rows require a separately reviewed reconciliation; they are never automatically deleted by the tool.
- To rebuild an ACTIVE unit, stop the services/jobs and reset its preparation state in the operator-controlled step before copying again. The API rejects an unready default engine; the rollout does not require keeping V1 available to users during this work.
- Image rollback uses the previous immutable digest. Retain additive tables and histories. Do not drop V2 data or modify release tags to roll back application code.

## Defaults and verification

V2 omitted weights are resolved by Python as price/body/wick/volume/volatility `.50/.07/.07/.30/.06`; V1 retains `.30/.30/.20/.15/.05`. Member and guest requests share these rules; explicit partial fields and zeroes remain authoritative. Spring stores and reuses the engine's effective options and hash unchanged.

Run Java small/medium tests with the existing disposable infrastructure contract, and run `python -m pytest operations/search_v2/test_manage.py -q` with a disposable `TEST_DB_URL`, credentials and pgvector. Operator tests create/drop isolated schemas and roles; never point them at a development or production database.
