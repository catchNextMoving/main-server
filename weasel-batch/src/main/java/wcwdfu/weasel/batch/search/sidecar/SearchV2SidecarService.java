package wcwdfu.weasel.batch.search.sidecar;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class SearchV2SidecarService {

    static final String ENGINE_ID = "v2";
    static final String ARTIFACT_KEY = "price-v1";
    private static final int EXPECTED_V2_UNITS = 68;

    private final JdbcTemplate jdbcTemplate;

    SearchV2SidecarService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void backfill() {
        for (BuildUnit unit : units("index_name is null", "PENDING", "COPYING", "FAILED")) {
            backfill(unit);
        }
    }

    void createIndexesAndValidate() {
        for (BuildUnit unit : units(
            "(status <> 'FAILED' or index_name is not null)",
            "COPIED",
            "INDEXING",
            "VALIDATING",
            "FAILED"
        )) {
            createIndexAndValidate(unit);
        }
    }

    void activate() {
        Integer total = jdbcTemplate.queryForObject("""
            select count(*)
            from search_engine_artifact_build
            where engine_id = ? and artifact_key = ?
            """, Integer.class, ENGINE_ID, ARTIFACT_KEY);
        Integer incomplete = jdbcTemplate.queryForObject("""
            select count(*)
            from search_engine_artifact_build
            where engine_id = ? and artifact_key = ?
              and status not in ('READY', 'ACTIVE')
            """, Integer.class, ENGINE_ID, ARTIFACT_KEY);
        if (total == null || total != EXPECTED_V2_UNITS || incomplete == null || incomplete > 0) {
            throw new IllegalStateException(
                "Search V2 sidecar cannot activate: total=" + total + ", incomplete=" + incomplete
            );
        }
        jdbcTemplate.update("""
            update search_engine_artifact_build
            set status = 'ACTIVE', updated_at = current_timestamp, completed_at = current_timestamp,
                error_message = null
            where engine_id = ? and artifact_key = ? and status = 'READY'
            """, ENGINE_ID, ARTIFACT_KEY);
    }

    void deactivate() {
        jdbcTemplate.update("""
            update search_engine_artifact_build
            set status = 'READY', updated_at = current_timestamp
            where engine_id = ? and artifact_key = ? and status = 'ACTIVE'
            """, ENGINE_ID, ARTIFACT_KEY);
    }

    List<StatusCount> status() {
        return jdbcTemplate.query("""
            select status, count(*) as unit_count
            from search_engine_artifact_build
            where engine_id = ? and artifact_key = ?
            group by status
            order by status
            """, (rs, rowNum) -> new StatusCount(rs.getString("status"), rs.getInt("unit_count")),
            ENGINE_ID, ARTIFACT_KEY);
    }

    private void backfill(BuildUnit unit) {
        if (unit.indexName() != null) return;
        mark(unit, "COPYING", null);
        try {
            Long lastMarketSymbolId = unit.lastMarketSymbolId();
            while (true) {
                Long nextMarketSymbolId = nextMarketSymbolId(unit, lastMarketSymbolId);
                if (nextMarketSymbolId == null) break;
                copyAndCheckpoint(unit, nextMarketSymbolId);
                lastMarketSymbolId = nextMarketSymbolId;
            }
            mark(unit, "COPIED", null);
        } catch (RuntimeException exception) {
            mark(unit, "FAILED", exception.getMessage());
            throw exception;
        }
    }

    private Long nextMarketSymbolId(BuildUnit unit, Long lastMarketSymbolId) {
        return jdbcTemplate.queryForObject("""
            select min(market_symbol_id)
            from %s
            where interval_code = ? and market_symbol_id > ?
            """.formatted(sourceTable(unit.windowSize())), Long.class,
            unit.intervalCode(), lastMarketSymbolId == null ? Long.MIN_VALUE : lastMarketSymbolId);
    }

    private void copyAndCheckpoint(BuildUnit unit, long marketSymbolId) {
        jdbcTemplate.update("""
            with copied as (
                insert into %s (
                    market_symbol_id, exchange, market_type, symbol, interval_code, window_size,
                    window_start_time, window_end_time, feature_version, price_embedding,
                    source_created_at, source_updated_at, updated_at
                )
                select
                    market_symbol_id, exchange, market_type, symbol, interval_code, window_size,
                    window_start_time, window_end_time, feature_version,
                    chart_window_price_embedding_v2(embedding), created_at, updated_at, current_timestamp
                from %s
                where interval_code = ? and market_symbol_id = ?
                on conflict (market_symbol_id, interval_code, window_start_time, feature_version)
                do update set
                    exchange = excluded.exchange,
                    market_type = excluded.market_type,
                    symbol = excluded.symbol,
                    window_size = excluded.window_size,
                    window_end_time = excluded.window_end_time,
                    price_embedding = excluded.price_embedding,
                    source_created_at = excluded.source_created_at,
                    source_updated_at = excluded.source_updated_at,
                    updated_at = current_timestamp
                returning 1
            )
            update search_engine_artifact_build
            set checkpoint_json = jsonb_set(checkpoint_json, '{lastMarketSymbolId}', to_jsonb(?::bigint), true),
                copied_row_count = copied_row_count + (select count(*) from copied),
                updated_at = current_timestamp,
                error_message = null
            where engine_id = ? and artifact_key = ? and shard_key = ?
            """.formatted(sidecarTable(unit.windowSize()), sourceTable(unit.windowSize())),
            unit.intervalCode(), marketSymbolId, marketSymbolId,
            ENGINE_ID, ARTIFACT_KEY, unit.shardKey());
    }

    private void createIndexAndValidate(BuildUnit unit) {
        String indexName = indexName(unit);
        try {
            jdbcTemplate.update("""
                update search_engine_artifact_build
                set status = 'INDEXING', index_name = ?, started_at = coalesce(started_at, current_timestamp),
                    updated_at = current_timestamp, error_message = null
                where engine_id = ? and artifact_key = ? and shard_key = ?
                """, indexName, ENGINE_ID, ARTIFACT_KEY, unit.shardKey());
            if (!validIndex(indexName)) {
                jdbcTemplate.execute("drop index concurrently if exists " + indexName);
                jdbcTemplate.execute("""
                    create index concurrently %s on %s using hnsw (price_embedding vector_l2_ops)
                    """.formatted(indexName, sidecarPartition(unit)));
            }
            jdbcTemplate.update("""
                update search_engine_artifact_build
                set status = 'VALIDATING', index_name = ?, updated_at = current_timestamp,
                    error_message = null
                where engine_id = ? and artifact_key = ? and shard_key = ?
                """, indexName, ENGINE_ID, ARTIFACT_KEY, unit.shardKey());
            validate(unit, indexName);
        } catch (RuntimeException exception) {
            mark(unit, "FAILED", exception.getMessage());
            throw exception;
        }
    }

    private void validate(BuildUnit unit, String indexName) {
        Long sourceCount = count(sourceTable(unit.windowSize()), unit.intervalCode());
        Long sidecarCount = count(sidecarTable(unit.windowSize()), unit.intervalCode());
        if (!sourceCount.equals(sidecarCount)) {
            throw new IllegalStateException(
                "Sidecar row count mismatch for " + unit.windowSize() + "/" + unit.intervalCode()
                    + ": source=" + sourceCount + ", sidecar=" + sidecarCount
            );
        }
        jdbcTemplate.update("""
            update search_engine_artifact_build
            set status = 'READY', source_row_count = ?, artifact_row_count = ?, index_name = ?,
                updated_at = current_timestamp, completed_at = current_timestamp, error_message = null
            where engine_id = ? and artifact_key = ? and shard_key = ?
            """, sourceCount, sidecarCount, indexName,
            ENGINE_ID, ARTIFACT_KEY, unit.shardKey());
    }

    private Long count(String table, String intervalCode) {
        return jdbcTemplate.queryForObject(
            "select count(*) from " + table + " where interval_code = ?",
            Long.class,
            intervalCode
        );
    }

    private boolean validIndex(String indexName) {
        Boolean valid = jdbcTemplate.queryForObject("""
            select coalesce(bool_and(i.indisvalid and i.indisready), false)
            from pg_index i
            join pg_class c on c.oid = i.indexrelid
            where c.relname = ?
            """, Boolean.class, indexName);
        return Boolean.TRUE.equals(valid);
    }

    private List<BuildUnit> units(String additionalPredicate, String... statuses) {
        String placeholders = String.join(", ", java.util.Collections.nCopies(statuses.length, "?"));
        Object[] arguments = new Object[statuses.length + 1];
        arguments[0] = ENGINE_ID;
        System.arraycopy(statuses, 0, arguments, 1, statuses.length);
        return jdbcTemplate.query("""
            select shard_key,
                   (checkpoint_json ->> 'windowSize')::integer as window_size,
                   checkpoint_json ->> 'intervalCode' as interval_code,
                   (checkpoint_json ->> 'lastMarketSymbolId')::bigint as last_market_symbol_id,
                   index_name
            from search_engine_artifact_build
            where engine_id = ? and artifact_key = '%s' and status in (%s) and %s
            order by window_size, interval_code
            """.formatted(ARTIFACT_KEY, placeholders, additionalPredicate), (rs, rowNum) -> new BuildUnit(
                rs.getString("shard_key"),
                rs.getInt("window_size"),
                rs.getString("interval_code"),
                rs.getObject("last_market_symbol_id", Long.class),
                rs.getString("index_name")
            ), arguments);
    }

    private void mark(BuildUnit unit, String status, String errorMessage) {
        jdbcTemplate.update("""
            update search_engine_artifact_build
            set status = ?, started_at = coalesce(started_at, current_timestamp),
                updated_at = current_timestamp,
                error_message = ?
            where engine_id = ? and artifact_key = ? and shard_key = ?
            """, status, truncate(errorMessage), ENGINE_ID, ARTIFACT_KEY, unit.shardKey());
    }

    private String truncate(String value) {
        if (value == null || value.length() <= 4_000) return value;
        return value.substring(0, 4_000);
    }

    private String sourceTable(int windowSize) {
        return "chart_window_feature_fixed_" + supportedWindowSize(windowSize);
    }

    private String sidecarTable(int windowSize) {
        return "chart_window_price_feature_v2_" + supportedWindowSize(windowSize);
    }

    private String sidecarPartition(BuildUnit unit) {
        return sidecarTable(unit.windowSize()) + "_" + unit.intervalCode();
    }

    private String indexName(BuildUnit unit) {
        return "idx_" + sidecarPartition(unit) + "_price_hnsw";
    }

    private int supportedWindowSize(int windowSize) {
        return switch (windowSize) {
            case 12, 24, 48, 72, 96, 120, 144, 168, 192, 216, 240 -> windowSize;
            default -> throw new IllegalArgumentException("Unsupported window size: " + windowSize);
        };
    }

    record BuildUnit(
        String shardKey,
        int windowSize,
        String intervalCode,
        Long lastMarketSymbolId,
        String indexName
    ) { }

    record StatusCount(String status, int unitCount) { }
}
