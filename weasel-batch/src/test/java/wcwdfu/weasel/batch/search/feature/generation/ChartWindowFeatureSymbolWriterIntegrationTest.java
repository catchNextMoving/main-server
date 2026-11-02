package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

@Tag("medium")
class ChartWindowFeatureSymbolWriterIntegrationTest {
    @Test
    void commitsAllRangesOnceAndRollsBackEarlierDeletesAndInsertsWhenALaterRangeFails() throws Exception {
        var properties = new Properties();
        properties.setProperty("user", System.getenv("DB_LOCAL_USERNAME"));
        properties.setProperty("password", System.getenv("DB_LOCAL_PASSWORD"));
        properties.setProperty("reWriteBatchedInserts", "true");
        try (Connection connection = DriverManager.getConnection(System.getenv("DB_LOCAL_URL"), properties);
             var ignored = isolatedSchema(connection)) {
            var commits = new AtomicInteger();
            var rollbacks = new AtomicInteger();
            var insertStatements = new AtomicInteger();
            var deleteStatements = new AtomicInteger();
            Connection observed = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
                    try {
                        if (method.getName().equals("prepareStatement") && arguments[0] instanceof String sql) {
                            if (sql.stripLeading().startsWith("insert into chart_window_feature")) insertStatements.incrementAndGet();
                            if (sql.stripLeading().startsWith("delete from chart_window_feature")) deleteStatements.incrementAndGet();
                        }
                        Object result = method.invoke(connection, arguments);
                        if (method.getName().equals("commit")) commits.incrementAndGet();
                        if (method.getName().equals("rollback")) rollbacks.incrementAndGet();
                        return result;
                    } catch (InvocationTargetException failure) { throw failure.getCause(); }
                });
            var dataSource = new SingleConnectionDataSource(observed, true);
            var jdbc = new JdbcTemplate(dataSource);
            // Session-local empty tables shadow the production names. They disappear when the connection closes.
            jdbc.execute("""
                create function chart_window_price_embedding_v2(source_embedding vector)
                returns vector language sql immutable strict parallel safe as $$
                    select array_agg(component order by position)::vector
                    from unnest(source_embedding::real[]) with ordinality as channels(component, position)
                    where (position - 1) % 4 = 0
                $$
                """);
            for (int size : new int[] {12, 24}) {
                jdbc.execute("""
                    create temporary table chart_window_feature_fixed_%d (
                        market_symbol_id bigint not null, exchange text, market_type text, symbol text,
                        interval_code text not null, window_size integer, window_start_time timestamptz not null,
                        window_end_time timestamptz, feature_version text not null, embedding vector(3),
                        price_change_pct double precision check (price_change_pct >= 0), volatility double precision,
                        avg_quote_volume numeric, max_quote_volume numeric, total_quote_volume numeric,
                        volume_spike_ratio double precision, volume_trend_slope double precision,
                        created_at timestamptz, updated_at timestamptz,
                        primary key(market_symbol_id, interval_code, window_start_time, feature_version)
                    )
                    """.formatted(size));
                jdbc.execute("""
                    create temporary table chart_window_price_feature_v2_%d (
                        market_symbol_id bigint not null, exchange text, market_type text, symbol text,
                        interval_code text not null, window_size integer, window_start_time timestamptz not null,
                        window_end_time timestamptz, feature_version text not null, price_embedding vector(1),
                        source_created_at timestamptz, source_updated_at timestamptz, updated_at timestamptz,
                        primary key(market_symbol_id, interval_code, window_start_time, feature_version)
                    )
                    """.formatted(size));
                assertThat(jdbc.queryForObject("select relpersistence::text from pg_class where oid=to_regclass(?)",
                    String.class, "chart_window_feature_fixed_" + size)).isEqualTo("t");
            }
            var manager = new DataSourceTransactionManager(dataSource);
            ChartWindowFeatureWriter rangeWriter = transactional(new ChartWindowFeatureWriter(jdbc), manager);
            ChartWindowFeatureSymbolWriter symbolWriter = transactional(new ChartWindowFeatureSymbolWriter(rangeWriter), manager);
            var coordinator = new ChartWindowFeatureWriteCoordinator(symbolWriter, 1);

            var initial = List.of(replacement(12, 1), replacement(24, 2));
            assertThat(coordinator.replaceAll(initial)).isEqualTo(2);
            assertThat(commits.get()).isEqualTo(1);
            assertThat(rollbacks.get()).isZero();

            // Retrying preserves row cardinality and reports both deleted and written rows, with one commit.
            assertThat(coordinator.replaceAll(initial)).isEqualTo(4);
            assertThat(commits.get()).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from chart_window_feature_fixed_12", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from chart_window_feature_fixed_24", Integer.class)).isEqualTo(1);

            assertThatThrownBy(() -> coordinator.replaceAll(List.of(replacement(12, 3), replacement(24, -1))))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(commits.get()).isEqualTo(2);
            assertThat(rollbacks.get()).isEqualTo(1);
            assertThat(jdbc.queryForObject("select price_change_pct from chart_window_feature_fixed_12", Double.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select price_change_pct from chart_window_feature_fixed_24", Double.class)).isEqualTo(2);
            // The gate is reusable after rollback, and both ranges commit together on retry.
            assertThat(coordinator.replaceAll(List.of(replacement(12, 3), replacement(24, 4)))).isEqualTo(4);
            assertThat(commits.get()).isEqualTo(3);

            var bulkWriter = transactional(new ChartWindowFeatureBulkWriter(rangeWriter), manager);
            assertThat(bulkWriter.replaceAll(List.of(List.of(replacement(12, 5)), List.of(replacement(24, 6))), 100))
                .containsExactly(2L, 2L);
            assertThat(commits.get()).isEqualTo(4);
            assertThatThrownBy(() -> bulkWriter.replaceAll(
                List.of(List.of(replacement(12, 7)), List.of(replacement(24, -1))), 100))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(commits.get()).isEqualTo(4);
            assertThat(rollbacks.get()).isEqualTo(2);
            assertThat(jdbc.queryForObject("select price_change_pct from chart_window_feature_fixed_12", Double.class)).isEqualTo(5);
            assertThat(jdbc.queryForObject("select price_change_pct from chart_window_feature_fixed_24", Double.class)).isEqualTo(6);
            assertThatThrownBy(() -> bulkWriter.replaceAll(
                List.of(List.of(replacement(12, 7)), List.of(replacement(12, 8))), 100))
                .isInstanceOf(IllegalArgumentException.class);
            assertThat(jdbc.queryForObject("select price_change_pct from chart_window_feature_fixed_12", Double.class)).isEqualTo(5);

            var many = java.util.stream.LongStream.range(100, 301)
                .mapToObj(id -> List.of(replacementForSymbol(12, id, id))).toList();
            insertStatements.set(0);
            int priorCommits = commits.get();
            assertThat(bulkWriter.replaceAll(many, 100)).allMatch(count -> count == 1L).hasSize(201);
            assertThat(insertStatements.get()).isEqualTo(3);
            assertThat(commits.get()).isEqualTo(priorCommits + 1);
            assertThat(jdbc.queryForObject("select count(*) from chart_window_feature_fixed_12 where market_symbol_id between 100 and 300 and price_change_pct=market_symbol_id and embedding='[1,2,3]'::vector", Integer.class)).isEqualTo(201);
            assertThat(jdbc.queryForObject("select count(*) from chart_window_price_feature_v2_12 where market_symbol_id between 100 and 300 and price_embedding='[1]'::vector", Integer.class)).isEqualTo(201);

            var skipTarget = new ChartWindowFeatureSymbolWriter(rangeWriter);
            org.springframework.test.util.ReflectionTestUtils.setField(skipTarget, "skipEmptyDeletes", true);
            var skipWriter = transactional(skipTarget, manager);
            var fresh = replacementForSymbol(12, 500, 8);
            var empty = rangeWriter.inspectRange(12, 500, "1h", "chart-window-v1", fresh.targetRange(), List.of());
            assertThat(empty.empty()).isTrue();
            deleteStatements.set(0);
            assertThat(skipWriter.replaceAll(List.of(new ChartWindowFeatureReplacement(12, 500, "1h", "chart-window-v1", fresh.targetRange(), fresh.rows(), true)))).isEqualTo(1);
            assertThat(deleteStatements.get()).isZero();
            var existing = rangeWriter.inspectRange(12, 500, "1h", "chart-window-v1", fresh.targetRange(), List.of());
            assertThat(existing.empty()).isFalse();
            assertThat(existing.matches()).isFalse();
            assertThat(skipWriter.replaceAll(List.of(replacementForSymbol(12, 500, 9)))).isEqualTo(2);
            assertThat(deleteStatements.get()).isEqualTo(1);
            assertThat(jdbc.queryForObject("select price_change_pct from chart_window_feature_fixed_12 where market_symbol_id=500", Double.class)).isEqualTo(9);
        }
    }

    private AutoCloseable isolatedSchema(Connection connection) throws SQLException {
        String schema = "feature_writer_" + UUID.randomUUID().toString().replace("-", "");
        try (var statement = connection.createStatement()) {
            statement.execute("create schema " + schema);
            statement.execute("set search_path to " + schema + ", public");
        }
        return () -> {
            try (var statement = connection.createStatement()) {
                statement.execute("set search_path to public");
                statement.execute("drop schema " + schema + " cascade");
            }
        };
    }

    @SuppressWarnings("unchecked")
    private <T> T transactional(T target, DataSourceTransactionManager manager) {
        var factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(manager);
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        factory.addAdvice(advice);
        return (T) factory.getProxy();
    }

    private ChartWindowFeatureReplacement replacement(int size, double change) {
        return replacementForSymbol(size, 1, change);
    }

    private ChartWindowFeatureReplacement replacementForSymbol(int size, long symbolId, double change) {
        Instant start = Instant.parse("2026-08-06T00:00:00Z");
        Instant end = start.plusSeconds(86400);
        var row = new ChartWindowFeatureRow(symbolId, "BINANCE", "SPOT", "BENCHMARK", "1h", size,
            start, end.minusSeconds(1), "chart-window-v1", "[1,2,3]", change, 1,
            BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, 1, 1);
        return new ChartWindowFeatureReplacement(size, symbolId, "1h", "chart-window-v1",
            new ChartWindowFeatureTargetRange(start, end, end, true), List.of(row));
    }
}
