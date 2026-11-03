"""Operator-only V2 preparation. Requires psycopg 3; uses libpq PG* credentials."""

import argparse
import json
import sys
from contextlib import contextmanager

import psycopg
from psycopg import sql
from psycopg.rows import dict_row
from psycopg.types.json import Jsonb

SIZES = (12, 24, 48, 72, 96, 120, 144)
INTERVALS = ("5m", "15m", "30m", "1h", "4h", "1d", "3d", "1w")
FEATURE_VERSION = "chart-window-v1"
EXPECTED = {f"{size}:{interval}" for size in SIZES for interval in INTERVALS}
LOCK = "weasel:search:v2-sidecar-build"


def emit(value): print(json.dumps(value, default=str, sort_keys=True), flush=True)  # fmt: skip


class Operator:
    def __init__(self, connection, schema):
        self.connection = connection
        self.schema = schema

    def table(self, name): return sql.Identifier(self.schema, name)  # fmt: skip

    def state(self):
        return self.connection.execute(
            "select * from search_engine_artifact_build "
            "where engine_id='v2' and artifact_key='price-v1' and status<>'RETIRED' order by shard_key"
        ).fetchall()

    def units(self):
        rows = self.state()
        if {row["shard_key"] for row in rows} != EXPECTED: raise RuntimeError("V2_ARTIFACT_SET_MISMATCH")  # fmt: skip # noqa: E701
        for row in rows:
            checkpoint = row["checkpoint_json"]
            if row["shard_key"] != f"{checkpoint['windowSize']}:{checkpoint['intervalCode']}": raise RuntimeError("V2_CHECKPOINT_MISMATCH")  # fmt: skip # noqa: E701
            if checkpoint.get("featureVersion") != FEATURE_VERSION: raise RuntimeError("V2_FEATURE_VERSION_MISMATCH")  # fmt: skip # noqa: E701
        return rows

    def names(self, unit):
        checkpoint = unit["checkpoint_json"]
        size, interval = checkpoint["windowSize"], checkpoint["intervalCode"]
        parent = f"chart_window_price_feature_v2_{size}"
        return f"chart_window_feature_fixed_{size}", parent, f"{parent}_{interval}"

    def mark(self, unit, status, **values):
        self.connection.execute(
            "update search_engine_artifact_build set status=%s, updated_at=current_timestamp, "
            "error_message=%s where engine_id='v2' and artifact_key='price-v1' and shard_key=%s",
            (status, values.get("error"), unit["shard_key"]),
        )

    @contextmanager
    def lock(self):
        acquired = self.connection.execute(
            "select pg_try_advisory_lock(hashtextextended(%s, 0)) as acquired", (LOCK,)
        ).fetchone()["acquired"]
        if not acquired: raise RuntimeError("V2_OPERATOR_ALREADY_RUNNING")  # fmt: skip # noqa: E701
        try:
            yield
        finally:
            self.connection.execute(
                "select pg_advisory_unlock(hashtextextended(%s, 0))", (LOCK,)
            )

    def preflight(self):
        identity = self.connection.execute(
            "select current_database() as database, current_user as role, "
            "current_setting('server_version') as postgres_version, "
            "(select extversion from pg_extension where extname='vector') as vector_version"
        ).fetchone()
        emit(identity)
        rows = self.connection.execute(
            "select c.relname, c.relkind, pg_get_userbyid(c.relowner) as owner, c.reltuples as estimated_rows, "
            "pg_relation_size(c.oid) as relation_bytes, "
            "has_table_privilege(c.oid, 'SELECT') as can_select, "
            "has_table_privilege(c.oid, 'INSERT') as can_insert, "
            "has_table_privilege(c.oid, 'UPDATE') as can_update, "
            "has_table_privilege(c.oid, 'DELETE') as can_delete, "
            "pg_has_role(c.relowner, 'USAGE') as can_use_owner_role "
            "from pg_class c join pg_namespace n on n.oid=c.relnamespace "
            "where n.nspname=%s and (c.relname like 'chart_window_feature_fixed_%%' "
            "or c.relname like 'chart_window_price_feature_v2_%%') and c.relkind in ('r','p') "
            "order by c.relname",
            (self.schema,),
        ).fetchall()
        emit({"relations": rows})

    def status(self):
        emit(
            {
                "engine": self.connection.execute(
                    "select engine_id, enabled, admin_selectable, default_engine, required_artifact_count "
                    "from search_engine_definition where engine_id in ('v1','v2') order by engine_id"
                ).fetchall(),
                "artifacts": self.state(),
            }
        )

    def backfill(self, unit, batch_size, max_batches, restart=False):
        if unit["status"] == "ACTIVE": raise RuntimeError("V2_DEACTIVATE_BEFORE_BACKFILL")  # fmt: skip # noqa: E701
        source, parent, _ = self.names(unit)
        checkpoint = dict(unit["checkpoint_json"])
        if restart:
            checkpoint.update(
                lastMarketSymbolId=None,
                lastWindowStartTime=None,
                lastFeatureVersion=None,
            )
        self.mark(unit, "COPYING")
        for _ in range(max_batches):
            with self.connection.transaction():
                clauses = sql.SQL("interval_code=%s and feature_version=%s")
                params = [checkpoint["intervalCode"], FEATURE_VERSION]
                if checkpoint.get("lastMarketSymbolId") is not None:
                    if checkpoint.get("lastWindowStartTime"):
                        clauses += sql.SQL(
                            " and (market_symbol_id,window_start_time,feature_version) > (%s,%s::timestamptz,%s)"
                        )
                        params.extend(
                            [
                                checkpoint["lastMarketSymbolId"],
                                checkpoint["lastWindowStartTime"],
                                checkpoint["lastFeatureVersion"],
                            ]
                        )
                    else:
                        clauses += sql.SQL(" and market_symbol_id>%s")
                        params.append(checkpoint["lastMarketSymbolId"])
                rows = self.connection.execute(
                    sql.SQL(
                        "select market_symbol_id,exchange,market_type,symbol,interval_code,window_size, "
                        "window_start_time,window_end_time,feature_version, "
                        "chart_window_price_embedding_v2(embedding)::text as price_embedding,created_at,updated_at "
                        "from {} where {} order by market_symbol_id,window_start_time,feature_version limit %s for share"
                    ).format(self.table(source), clauses),
                    [*params, batch_size],
                ).fetchall()
                if not rows:
                    self.mark(unit, "COPIED")
                    emit({"unit": unit["shard_key"], "status": "COPIED"})
                    return True
                insert = sql.SQL(
                    "insert into {} as target (market_symbol_id,exchange,market_type,symbol,interval_code,window_size, "
                    "window_start_time,window_end_time,feature_version,price_embedding,source_created_at,source_updated_at) "
                    "values (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s::vector,%s,%s) "
                    "on conflict (market_symbol_id,interval_code,window_start_time,feature_version) do update set "
                    "exchange=excluded.exchange,market_type=excluded.market_type,symbol=excluded.symbol, "
                    "window_size=excluded.window_size,window_end_time=excluded.window_end_time, "
                    "price_embedding=excluded.price_embedding,source_created_at=excluded.source_created_at, "
                    "source_updated_at=excluded.source_updated_at,updated_at=current_timestamp "
                    "where target.source_updated_at<=excluded.source_updated_at"
                ).format(self.table(parent))
                with self.connection.cursor() as cursor:
                    cursor.executemany(insert, [tuple(row.values()) for row in rows])
                    written = cursor.rowcount
                last = rows[-1]
                checkpoint.update(
                    lastMarketSymbolId=last["market_symbol_id"],
                    lastWindowStartTime=last["window_start_time"].isoformat(),
                    lastFeatureVersion=last["feature_version"],
                )
                self.connection.execute(
                    "update search_engine_artifact_build set checkpoint_json=%s, copied_row_count=copied_row_count+%s, "
                    "updated_at=current_timestamp, error_message=null "
                    "where engine_id='v2' and artifact_key='price-v1' and shard_key=%s",
                    (Jsonb(checkpoint), written, unit["shard_key"]),
                )
            emit(
                {
                    "unit": unit["shard_key"],
                    "processed": len(rows),
                    "written": written,
                    "status": "COPYING",
                }
            )
        return False

    def index_info(self, unit):
        _, _, leaf = self.names(unit)
        name = f"idx_{leaf}_price_hnsw"
        row = self.connection.execute(
            "select c.oid, i.indisvalid, i.indisready, t.relname as table_name, am.amname, "
            "a.attname, op.opcname, i.indnkeyatts, i.indnatts, "
            "i.indpred is null and i.indexprs is null as plain "
            "from pg_class c join pg_namespace n on n.oid=c.relnamespace "
            "join pg_index i on i.indexrelid=c.oid join pg_class t on t.oid=i.indrelid "
            "join pg_am am on am.oid=c.relam "
            "left join pg_attribute a on a.attrelid=t.oid and a.attnum=i.indkey[0] "
            "left join pg_opclass op on op.oid=i.indclass[0] "
            "where n.nspname=%s and c.relname=%s",
            (self.schema, name),
        ).fetchone()
        if row and (row["table_name"], row["amname"], row["attname"], row["opcname"], row["indnkeyatts"], row["indnatts"], row["plain"]) != (leaf, "hnsw", "price_embedding", "vector_l2_ops", 1, 1, True): raise RuntimeError("V2_INDEX_DEFINITION_MISMATCH")  # fmt: skip # noqa: E701
        return name, row

    def index(self, unit, repair_invalid=False):
        if unit["status"] not in ("COPIED", "INDEXING", "VALIDATING", "FAILED", "READY"): raise RuntimeError("V2_BACKFILL_REQUIRED")  # fmt: skip # noqa: E701
        name, info = self.index_info(unit)
        if info and not (info["indisvalid"] and info["indisready"]):
            if not repair_invalid: raise RuntimeError("V2_INVALID_INDEX_REQUIRES_EXPLICIT_REPAIR")  # fmt: skip # noqa: E701
            self.connection.execute(
                sql.SQL("drop index concurrently {}").format(self.table(name))
            )
            info = None
        self.mark(unit, "INDEXING")
        _, parent, leaf = self.names(unit)
        if info is None:
            self.connection.execute(
                sql.SQL(
                    "create index concurrently {} on {} using hnsw (price_embedding vector_l2_ops)"
                ).format(sql.Identifier(name), self.table(leaf))
            )
        self.connection.execute(sql.SQL("analyze {}").format(self.table(leaf)))
        self.connection.execute(sql.SQL("analyze {}").format(self.table(parent)))
        self.connection.execute(
            "update search_engine_artifact_build set index_name=%s where engine_id='v2' "
            "and artifact_key='price-v1' and shard_key=%s",
            (name, unit["shard_key"]),
        )
        self.mark(unit, "VALIDATING")

    def validate(self, unit):
        source, parent, _ = self.names(unit)
        _, index = self.index_info(unit)
        if not index or not (index["indisvalid"] and index["indisready"]): raise RuntimeError("V2_VALID_INDEX_REQUIRED")  # fmt: skip # noqa: E701
        with self.connection.transaction():
            self.connection.execute("set transaction isolation level repeatable read")
            counts = self.connection.execute(
                sql.SQL(
                    "with source as (select * from {} where interval_code=%s and feature_version=%s), "
                    "target as (select * from {} where interval_code=%s and feature_version=%s) "
                    "select count(s.market_symbol_id) as source_rows,count(t.market_symbol_id) as target_rows, "
                    "count(*) filter(where s.market_symbol_id is null) as extra_rows, "
                    "count(*) filter(where t.market_symbol_id is null) as missing_rows, "
                    "count(*) filter(where s.market_symbol_id is not null and t.market_symbol_id is not null and "
                    "(t.price_embedding is distinct from chart_window_price_embedding_v2(s.embedding) "
                    "or (t.exchange,t.market_type,t.symbol,t.window_size,t.window_end_time) is distinct from "
                    "(s.exchange,s.market_type,s.symbol,s.window_size,s.window_end_time) "
                    "or t.source_updated_at<s.updated_at)) as stale_rows "
                    "from source s full join target t using(market_symbol_id,interval_code,window_start_time,feature_version)"
                ).format(self.table(source), self.table(parent)),
                (unit["checkpoint_json"]["intervalCode"], FEATURE_VERSION) * 2,
            ).fetchone()
            emit({"unit": unit["shard_key"], **counts})
            if any(counts[key] for key in ("extra_rows", "missing_rows", "stale_rows")): raise RuntimeError("V2_DATA_VALIDATION_FAILED")  # fmt: skip # noqa: E701
            self.connection.execute(
                "update search_engine_artifact_build set status=case when status='ACTIVE' then 'ACTIVE' else 'READY' end, "
                "source_row_count=%s,artifact_row_count=%s,completed_at=current_timestamp,updated_at=current_timestamp, "
                "error_message=null where engine_id='v2' and artifact_key='price-v1' and shard_key=%s",
                (counts["source_rows"], counts["target_rows"], unit["shard_key"]),
            )

    def activate(self):
        with self.connection.transaction():
            definition = self.connection.execute(
                "select enabled,required_artifact_count from search_engine_definition where engine_id='v2' for update"
            ).fetchone()
            if not definition or not definition["enabled"] or definition["required_artifact_count"] != len(EXPECTED): raise RuntimeError("V2_ENGINE_NOT_PREPARED")  # fmt: skip # noqa: E701
            self.connection.execute(
                "select shard_key from search_engine_artifact_build where engine_id='v2' "
                "and artifact_key='price-v1' and status<>'RETIRED' for update"
            ).fetchall()
            units = self.units()
            for unit in units:
                if unit["status"] not in ("READY", "ACTIVE"): raise RuntimeError("V2_ALL_UNITS_MUST_BE_READY")  # fmt: skip # noqa: E701
                if unit["source_row_count"] is None or unit["source_row_count"] != unit["artifact_row_count"] or unit["completed_at"] is None: raise RuntimeError("V2_VALIDATION_REQUIRED")  # fmt: skip # noqa: E701
                name, index = self.index_info(unit)
                if not index or not (index["indisvalid"] and index["indisready"]) or unit["index_name"] != name: raise RuntimeError("V2_VALID_INDEX_REQUIRED")  # fmt: skip # noqa: E701
            self.connection.execute(
                "update search_engine_artifact_build set status='ACTIVE',updated_at=current_timestamp "
                "where engine_id='v2' and artifact_key='price-v1' and status='READY'"
            )
            self.connection.execute(
                "update search_engine_definition set default_engine=false,updated_at=current_timestamp "
                "where default_engine and engine_id<>'v2'"
            )
            self.connection.execute(
                "update search_engine_definition set default_engine=true,updated_at=current_timestamp where engine_id='v2'"
            )
        emit({"default_engine": "v2", "active_units": len(units)})


def arguments(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "command",
        choices=("preflight", "status", "backfill", "index", "validate", "activate"),
    )
    parser.add_argument(
        "--database",
        required=True,
        help="Expected database name; host/user/password use libpq PG* settings",
    )
    parser.add_argument("--schema", default="public")
    parser.add_argument("--execute", action="store_true")
    parser.add_argument("--all", action="store_true")
    parser.add_argument("--window-size", type=int, choices=SIZES)
    parser.add_argument("--interval", choices=INTERVALS)
    parser.add_argument("--batch-size", type=int, default=1000)
    parser.add_argument("--max-batches", type=int, default=20)
    parser.add_argument("--statement-timeout-seconds", type=int, default=60)
    parser.add_argument("--lock-timeout-seconds", type=int, default=5)
    parser.add_argument(
        "--restart",
        action="store_true",
        help="Replay source without deleting target data",
    )
    parser.add_argument("--repair-invalid-index", action="store_true")
    args = parser.parse_args(argv)
    if args.command == "activate" and not args.all: parser.error("activation requires --all")  # fmt: skip # noqa: E701
    if args.command not in ("preflight", "status"):
        if not args.execute: parser.error("mutating commands require --execute")  # fmt: skip # noqa: E701
        if args.all == bool(args.window_size or args.interval): parser.error("choose --all or both --window-size and --interval")  # fmt: skip # noqa: E701
        if not args.all and not (args.window_size and args.interval): parser.error("both --window-size and --interval are required")  # fmt: skip # noqa: E701
    if not 1 <= args.batch_size <= 10000 or not 1 <= args.max_batches <= 10000: parser.error("batch sizes must be bounded positive values")  # fmt: skip # noqa: E701
    if args.statement_timeout_seconds <= 0 or args.lock_timeout_seconds <= 0: parser.error("timeouts must be positive")  # fmt: skip # noqa: E701
    return args


def main(argv=None):
    args = arguments(argv)
    read_only = args.command in ("preflight", "status")
    try:
        with psycopg.connect(
            dbname=args.database,
            connect_timeout=5,
            application_name="search-v2-operator",
            autocommit=True,
            row_factory=dict_row,
        ) as connection:
            connection.execute(
                "select set_config('search_path',%s,false)",
                (sql.Identifier(args.schema).as_string(connection) + ", public",),
            )
            connection.execute(
                "select set_config('statement_timeout',%s,false),set_config('lock_timeout',%s,false),set_config('default_transaction_read_only',%s,false)",
                (
                    str(args.statement_timeout_seconds * 1000),
                    str(args.lock_timeout_seconds * 1000),
                    "on" if read_only else "off",
                ),
            )
            operator = Operator(connection, args.schema)
            if read_only:
                getattr(operator, args.command)()
                return 0
            with operator.lock():
                for name in (
                    "search_engine_artifact_build",
                    "search_engine_definition",
                ):
                    exists = connection.execute(
                        "select to_regclass(%s) is not null as present",
                        (operator.table(name).as_string(connection),),
                    ).fetchone()["present"]
                    if not exists: raise RuntimeError("V2_MIGRATION_REQUIRED_IN_SELECTED_SCHEMA")  # fmt: skip # noqa: E701
                units = operator.units()
                if args.command == "activate":
                    operator.activate()
                    return 0
                if not args.all: units = [unit for unit in units if unit["shard_key"] == f"{args.window_size}:{args.interval}"]  # fmt: skip # noqa: E701
                complete = True
                for unit in units:
                    try:
                        if args.command == "backfill":
                            complete &= operator.backfill(
                                unit, args.batch_size, args.max_batches, args.restart
                            )
                        elif args.command == "index":
                            operator.index(unit, args.repair_invalid_index)
                        else:
                            operator.validate(unit)
                    except (psycopg.Error, RuntimeError) as error:
                        if unit["status"] != "ACTIVE" or args.command == "validate": operator.mark(unit, "FAILED", error=type(error).__name__)  # fmt: skip # noqa: E701
                        raise
                return 0 if complete else 75
    except psycopg.Error as error:
        emit({"error": type(error).__name__, "sqlstate": error.sqlstate})
        return 1
    except RuntimeError as error:
        emit({"error": str(error)})
        return 1


if __name__ == "__main__": sys.exit(main())  # fmt: skip # noqa: E701
