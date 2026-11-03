"""Real PostgreSQL tests; run only against a disposable TEST_DB_URL database."""

import importlib.util
import os
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import psycopg
import pytest
from psycopg import sql
from psycopg.rows import dict_row

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location(
    "search_v2_manage", Path(__file__).with_name("manage.py")
)
manage = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(manage)
MIGRATIONS = ROOT / "weasel-core/src/main/resources/db"


@pytest.fixture
def database():
    url = os.getenv("TEST_DB_URL")
    if not url: pytest.skip("TEST_DB_URL must point to a disposable PostgreSQL instance")  # fmt: skip # noqa: E701
    schema = "v2_operator_" + uuid.uuid4().hex
    with psycopg.connect(
        url.removeprefix("jdbc:"),
        user=os.getenv("TEST_DB_USERNAME"),
        password=os.getenv("TEST_DB_PASSWORD"),
        autocommit=True,
        row_factory=dict_row,
    ) as connection:
        connection.execute(sql.SQL("create schema {}").format(sql.Identifier(schema)))
        connection.execute(
            sql.SQL("set search_path to {}, public").format(sql.Identifier(schema))
        )
        try:
            connection.execute("create table market_symbol (id bigint primary key)")
            connection.execute("insert into market_symbol values (1), (2)")
            connection.execute(
                "create table kline_interval (code varchar(10) primary key)"
            )
            with connection.cursor() as cursor:
                cursor.executemany(
                    "insert into kline_interval values (%s)",
                    [(value,) for value in manage.INTERVALS],
                )
            connection.execute(
                "create table chart_search_request (id bigint primary key)"
            )
            connection.execute(
                (
                    MIGRATIONS / "migration/V40__create_search_engine_registry.sql"
                ).read_text(encoding="utf-8")
            )
            for size in manage.SIZES:
                connection.execute(
                    sql.SQL(
                        "create table {} (market_symbol_id bigint,exchange text,market_type text,symbol text, "
                        "interval_code text,window_size integer,window_start_time timestamptz,window_end_time timestamptz, "
                        "feature_version text,embedding vector({}),created_at timestamptz,updated_at timestamptz, "
                        "primary key(market_symbol_id,interval_code,window_start_time,feature_version))"
                    ).format(
                        sql.Identifier(f"chart_window_feature_fixed_{size}"),
                        sql.Literal(size * 4),
                    )
                )
            yield connection, schema
        finally:
            connection.execute("set search_path to public")
            connection.execute(
                sql.SQL("drop schema {} cascade").format(sql.Identifier(schema))
            )


def migrate(connection):
    connection.execute(
        (MIGRATIONS / "migration/V52__create_search_v2_price_sidecar.sql").read_text(
            encoding="utf-8"
        )
    )


def seed(connection):
    vector = (
        "["
        + ",".join(str(value) for _ in range(12) for value in (0.5, 0.2, 0.1, 0.1))
        + "]"
    )
    connection.execute(
        "insert into chart_window_feature_fixed_12 select 1,'BINANCE','SPOT','BTCUSDT','1h',12, "
        "'2024-01-01'::timestamptz + n*interval '1 day', "
        "'2024-01-01'::timestamptz + n*interval '1 day' + interval '12 hours', "
        "'chart-window-v1',%s::vector,'2024-01-01'::timestamptz,'2024-01-01'::timestamptz "
        "from generate_series(0,2) n",
        (vector,),
    )


def unit(operator):
    return next(row for row in operator.units() if row["shard_key"] == "12:1h")


def test_migration_creates_empty_56_units_and_retains_v1_default(database):
    connection, schema = database
    migrate(connection)
    operator = manage.Operator(connection, schema)
    assert len(operator.units()) == 56
    assert (
        connection.execute(
            "select engine_id from search_engine_definition where default_engine"
        ).fetchone()["engine_id"]
        == "v1"
    )
    assert (
        connection.execute(
            "select count(*) as n from chart_window_price_feature_v2_12"
        ).fetchone()["n"]
        == 0
    )
    assert (
        connection.execute(
            "select count(*) as n from pg_class c join pg_namespace n on n.oid=c.relnamespace join pg_am a on a.oid=c.relam where n.nspname=%s and a.amname='hnsw'",
            (schema,),
        ).fetchone()["n"]
        == 0
    )


def test_migration_resolves_extension_with_schema_only_search_path(database):
    connection, schema = database
    connection.execute(sql.SQL("set search_path to {}").format(sql.Identifier(schema)))
    migrate(connection)
    assert (
        connection.execute(
            "select chart_window_price_embedding_v2('[1,2,3,4,5,6,7,8]'::public.vector)::text as value"
        ).fetchone()["value"]
        == "[1,5]"
    )
    assert len(manage.Operator(connection, schema).units()) == 56


def test_migration_adopts_legacy_schema_without_copying_or_deleting_data(database):
    connection, schema = database
    connection.execute(
        (Path(__file__).with_name("fixtures") / "legacy_price_sidecar.sql").read_text(
            encoding="utf-8"
        )
    )
    seed(connection)
    connection.execute(
        "insert into chart_window_price_feature_v2_12 select market_symbol_id,exchange,market_type,symbol,interval_code,window_size,window_start_time,window_end_time,feature_version,chart_window_price_embedding_v2(embedding),created_at,updated_at,current_timestamp from chart_window_feature_fixed_12"
    )
    migrate(connection)
    assert len(manage.Operator(connection, schema).units()) == 56
    assert (
        connection.execute(
            "select count(*) as n from search_engine_artifact_build where status='RETIRED'"
        ).fetchone()["n"]
        == 12
    )
    assert (
        connection.execute(
            "select count(*) as n from chart_window_price_feature_v2_12"
        ).fetchone()["n"]
        == 3
    )


def test_backfill_commits_bounded_chunks_resumes_and_does_not_overwrite_newer_rows(
    database,
):
    connection, schema = database
    migrate(connection)
    seed(connection)
    operator = manage.Operator(connection, schema)
    assert not operator.backfill(unit(operator), 1, 1)
    checkpoint = unit(operator)["checkpoint_json"]
    assert checkpoint["lastMarketSymbolId"] == 1
    assert checkpoint["lastWindowStartTime"] is not None
    assert operator.backfill(unit(operator), 1, 10)
    assert (
        connection.execute(
            "select count(*) as n from chart_window_price_feature_v2_12"
        ).fetchone()["n"]
        == 3
    )
    connection.execute(
        "update chart_window_price_feature_v2_12 set source_updated_at='2050-01-01',symbol='NEWER'"
    )
    assert operator.backfill(unit(operator), 2, 10, restart=True)
    assert (
        connection.execute(
            "select count(*) as n from chart_window_price_feature_v2_12 where symbol='NEWER'"
        ).fetchone()["n"]
        == 3
    )


def test_real_concurrent_hnsw_and_full_validation_detect_stale_vectors(database):
    connection, schema = database
    migrate(connection)
    seed(connection)
    operator = manage.Operator(connection, schema)
    assert operator.backfill(unit(operator), 2, 10)
    operator.index(unit(operator))
    operator.validate(unit(operator))
    assert unit(operator)["status"] == "READY"
    assert unit(operator)["source_row_count"] == 3
    connection.execute(
        "update chart_window_price_feature_v2_12 set price_embedding='[0,0,0,0,0,0,0,0,0,0,0,0]'"
    )
    with pytest.raises(RuntimeError, match="V2_DATA_VALIDATION_FAILED"):
        operator.validate(unit(operator))


def test_index_definition_mismatch_is_not_silently_dropped(database):
    connection, schema = database
    migrate(connection)
    operator = manage.Operator(connection, schema)
    connection.execute(
        "create index idx_chart_window_price_feature_v2_12_1h_price_hnsw on chart_window_price_feature_v2_12_1h (market_symbol_id)"
    )
    with pytest.raises(RuntimeError, match="V2_INDEX_DEFINITION_MISMATCH"):
        operator.index_info(unit(operator))
    assert connection.execute(
        "select to_regclass('idx_chart_window_price_feature_v2_12_1h_price_hnsw') is not null as present"
    ).fetchone()["present"]


def test_operator_lock_prevents_a_second_session(database):
    connection, schema = database
    operator = manage.Operator(connection, schema)
    with operator.lock():
        with psycopg.connect(
            connection.info.dsn,
            password=os.getenv("TEST_DB_PASSWORD"),
            autocommit=True,
            row_factory=dict_row,
        ) as other:
            with pytest.raises(RuntimeError, match="V2_OPERATOR_ALREADY_RUNNING"):
                with manage.Operator(other, schema).lock(): pass  # fmt: skip # noqa: E701


def test_activation_requires_all_validated_units_and_is_atomic(database):
    connection, schema = database
    migrate(connection)
    operator = manage.Operator(connection, schema)
    with pytest.raises(RuntimeError, match="V2_ALL_UNITS_MUST_BE_READY"): operator.activate()  # fmt: skip # noqa: E701
    assert (
        connection.execute(
            "select engine_id from search_engine_definition where default_engine"
        ).fetchone()["engine_id"]
        == "v1"
    )
    for target in operator.units():
        assert operator.backfill(target, 1, 1)
        target = next(
            row for row in operator.units() if row["shard_key"] == target["shard_key"]
        )
        operator.index(target)
        operator.validate(target)
    operator.activate()
    assert (
        connection.execute(
            "select engine_id from search_engine_definition where default_engine"
        ).fetchone()["engine_id"]
        == "v2"
    )
    assert all(row["status"] == "ACTIVE" for row in operator.units())
    operator.activate()


def test_write_commands_require_explicit_execution_and_target():
    with pytest.raises(SystemExit): manage.arguments(["backfill", "--database", "example"])  # fmt: skip # noqa: E701
    with pytest.raises(SystemExit): manage.arguments(["index", "--database", "example", "--execute"])  # fmt: skip # noqa: E701


def test_read_only_role_cannot_execute_backfill(database):
    connection, schema = database
    migrate(connection)
    operator = manage.Operator(connection, schema)
    target = unit(operator)
    role = "v2_reader_" + uuid.uuid4().hex
    connection.execute(sql.SQL("create role {}").format(sql.Identifier(role)))
    try:
        connection.execute(
            sql.SQL("grant usage on schema {} to {}").format(
                sql.Identifier(schema), sql.Identifier(role)
            )
        )
        connection.execute(
            sql.SQL("grant select on all tables in schema {} to {}").format(
                sql.Identifier(schema), sql.Identifier(role)
            )
        )
        connection.execute(sql.SQL("set role {}").format(sql.Identifier(role)))
        assert operator.units()
        with pytest.raises(psycopg.errors.InsufficientPrivilege): operator.backfill(target, 1, 1)  # fmt: skip # noqa: E701
    finally:
        connection.execute("reset role")
        connection.execute(sql.SQL("drop owned by {}").format(sql.Identifier(role)))
        connection.execute(sql.SQL("drop role {}").format(sql.Identifier(role)))


def test_cli_preserves_partial_copy_exit_code_and_read_only_preflight(
    database, monkeypatch
):
    connection, schema = database
    migrate(connection)
    seed(connection)
    for key, value in {
        "PGHOST": connection.info.host,
        "PGPORT": str(connection.info.port),
        "PGUSER": connection.info.user,
        "PGPASSWORD": os.getenv("TEST_DB_PASSWORD"),
    }.items():
        monkeypatch.setenv(key, value)
    common = ["--database", connection.info.dbname, "--schema", schema]
    assert manage.main(["preflight", *common]) == 0
    assert manage.main(["status", *common]) == 0
    target = ["--window-size", "12", "--interval", "1h", "--execute"]
    assert (
        manage.main(
            ["backfill", *common, *target, "--batch-size", "1", "--max-batches", "1"]
        )
        == 75
    )
    assert manage.main(["backfill", *common, *target]) == 0
    assert manage.main(["index", *common, *target]) == 0
    assert manage.main(["validate", *common, *target]) == 0
    assert unit(manage.Operator(connection, schema))["status"] == "READY"


def test_failed_chunk_preserves_previous_committed_checkpoint(database):
    connection, schema = database
    migrate(connection)
    seed(connection)
    operator = manage.Operator(connection, schema)
    assert not operator.backfill(unit(operator), 1, 1)
    checkpoint = unit(operator)["checkpoint_json"]
    connection.execute(
        "alter table chart_window_price_feature_v2_12 add constraint test_chunk_failure check (window_start_time<'2024-01-03'::timestamptz)"
    )
    with pytest.raises(psycopg.errors.CheckViolation): operator.backfill(unit(operator), 2, 1)  # fmt: skip # noqa: E701
    assert unit(operator)["checkpoint_json"] == checkpoint
    assert (
        connection.execute(
            "select count(*) as n from chart_window_price_feature_v2_12"
        ).fetchone()["n"]
        == 1
    )
    connection.execute(
        "alter table chart_window_price_feature_v2_12 drop constraint test_chunk_failure"
    )
    assert operator.backfill(unit(operator), 2, 10)


def test_copy_waits_for_fixed_first_delete_and_does_not_restore_deleted_sidecar(
    database,
):
    connection, schema = database
    migrate(connection)
    seed(connection)
    operator = manage.Operator(connection, schema)
    assert operator.backfill(unit(operator), 10, 10)
    settings = dict(password=os.getenv("TEST_DB_PASSWORD"), row_factory=dict_row)

    def copy():
        with psycopg.connect(
            connection.info.dsn,
            **settings,
            autocommit=True,
            application_name="v2-test-copy",
            options="-c statement_timeout=5000",
        ) as worker:
            worker.execute(
                sql.SQL("set search_path to {},public").format(sql.Identifier(schema))
            )
            other = manage.Operator(worker, schema)
            return other.backfill(unit(other), 10, 10, restart=True)

    with psycopg.connect(connection.info.dsn, **settings) as writer:
        writer.execute(
            sql.SQL("set search_path to {},public").format(sql.Identifier(schema))
        )
        writer.execute(
            "delete from chart_window_feature_fixed_12 where window_start_time='2024-01-01'::timestamptz"
        )
        writer.execute(
            "delete from chart_window_price_feature_v2_12 where window_start_time='2024-01-01'::timestamptz"
        )
        with ThreadPoolExecutor(max_workers=1) as executor:
            future = executor.submit(copy)
            try:
                deadline = time.monotonic() + 4
                waiting = False
                while time.monotonic() < deadline:
                    waiting = connection.execute(
                        "select exists(select 1 from pg_stat_activity where application_name='v2-test-copy' and wait_event_type='Lock') as waiting"
                    ).fetchone()["waiting"]
                    if waiting: break  # fmt: skip # noqa: E701
                    time.sleep(0.02)
                assert waiting
            finally:
                writer.commit()
            assert future.result(timeout=8)
    assert (
        connection.execute(
            "select count(*) as n from chart_window_price_feature_v2_12"
        ).fetchone()["n"]
        == 2
    )
    operator.index(unit(operator))
    operator.validate(unit(operator))
    assert unit(operator)["source_row_count"] == 2
