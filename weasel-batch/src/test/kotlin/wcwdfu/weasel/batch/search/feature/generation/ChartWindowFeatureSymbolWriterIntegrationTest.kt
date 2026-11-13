package wcwdfu.weasel.batch.search.feature.generation

import java.util.Properties
import java.util.UUID

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.aop.framework.ProxyFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource
import org.springframework.transaction.interceptor.TransactionInterceptor
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.time.Instant
import java.util.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.LongFunction
import java.util.function.Predicate
import java.util.stream.LongStream

@Tag("medium")
class ChartWindowFeatureSymbolWriterIntegrationTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun commitsAllRangesOnceAndRollsBackEarlierDeletesAndInsertsWhenALaterRangeFails() {
        val properties = Properties()
        properties.setProperty("user", System.getenv("DB_LOCAL_USERNAME"))
        properties.setProperty("password", System.getenv("DB_LOCAL_PASSWORD"))
        properties.setProperty("reWriteBatchedInserts", "true")
        DriverManager.getConnection(System.getenv("DB_LOCAL_URL"), properties).use { connection ->
            isolatedSchema(connection).use { ignored ->
                val commits = AtomicInteger()
                val rollbacks = AtomicInteger()
                val insertStatements = AtomicInteger()
                val deleteStatements = AtomicInteger()
                val observed = Proxy.newProxyInstance(
                    javaClass.getClassLoader(),
                    arrayOf<Class<*>>(Connection::class.java),
                    InvocationHandler { proxy: Any?, method: Method?, arguments: Array<Any?>? ->
                        try {
                            if (method!!.getName() == "prepareStatement" && arguments!![0] is String) {
                                val sql = arguments[0] as String
                                if (sql.trimStart()
                                        .startsWith("insert into chart_window_feature")
                                ) insertStatements.incrementAndGet()
                                if (sql.trimStart()
                                        .startsWith("delete from chart_window_feature")
                                ) deleteStatements.incrementAndGet()
                            }
                            val result = method.invoke(connection, *(arguments ?: emptyArray()))
                            if (method.getName() == "commit") commits.incrementAndGet()
                            if (method.getName() == "rollback") rollbacks.incrementAndGet()
                            return@InvocationHandler result
                        } catch (failure: InvocationTargetException) {
                            throw requireNotNull(failure.cause)
                        }
                    }) as Connection
                val dataSource = SingleConnectionDataSource(observed, true)
                val jdbc = JdbcTemplate(dataSource)
                // Session-local empty tables shadow the production names. They disappear when the connection closes.
                jdbc.execute(
                    """create function chart_window_price_embedding_v2(source_embedding vector)
returns vector language sql immutable strict parallel safe as ${'$'}${'$'}
    select array_agg(component order by position)::vector
    from unnest(source_embedding::real[]) with ordinality as channels(component, position)
    where (position - 1) % 4 = 0
${'$'}${'$'}"""
                )
                for (size in intArrayOf(12, 24)) {
                    jdbc.execute(
                        """create temporary table chart_window_feature_fixed_%d (
    market_symbol_id bigint not null, exchange text, market_type text, symbol text,
    interval_code text not null, window_size integer, window_start_time timestamptz not null,
    window_end_time timestamptz, feature_version text not null, embedding vector(3),
    price_change_pct double precision check (price_change_pct >= 0), volatility double precision,
    avg_quote_volume numeric, max_quote_volume numeric, total_quote_volume numeric,
    volume_spike_ratio double precision, volume_trend_slope double precision,
    created_at timestamptz, updated_at timestamptz,
    primary key(market_symbol_id, interval_code, window_start_time, feature_version)
)""".format(size)
                    )
                    jdbc.execute(
                        """create temporary table chart_window_price_feature_v2_%d (
    market_symbol_id bigint not null, exchange text, market_type text, symbol text,
    interval_code text not null, window_size integer, window_start_time timestamptz not null,
    window_end_time timestamptz, feature_version text not null, price_embedding vector(1),
    source_created_at timestamptz, source_updated_at timestamptz, updated_at timestamptz,
    primary key(market_symbol_id, interval_code, window_start_time, feature_version)
)""".format(size)
                    )
                    Assertions.assertThat(
                        jdbc.queryForObject<String>(
                            "select relpersistence::text from pg_class where oid=to_regclass(?)",
                            String::class.java, "chart_window_feature_fixed_" + size
                        )
                    ).isEqualTo("t")
                }
                val manager = DataSourceTransactionManager(dataSource)
                val rangeWriter = transactional<ChartWindowFeatureWriter?>(ChartWindowFeatureWriter(jdbc), manager)!!
                val symbolWriter = transactional<ChartWindowFeatureSymbolWriter?>(
                    ChartWindowFeatureSymbolWriter(rangeWriter),
                    manager
                )!!
                val coordinator = ChartWindowFeatureWriteCoordinator(symbolWriter, 1)

                val initial = java.util.List.of<ChartWindowFeatureReplacement>(replacement(12, 1.0), replacement(24, 2.0))
                Assertions.assertThat(coordinator.replaceAll(initial)).isEqualTo(2)
                Assertions.assertThat(commits.get()).isEqualTo(1)
                Assertions.assertThat(rollbacks.get()).isZero()

                // Retrying preserves row cardinality and reports both deleted and written rows, with one commit.
                Assertions.assertThat(coordinator.replaceAll(initial)).isEqualTo(4)
                Assertions.assertThat(commits.get()).isEqualTo(2)
                Assertions.assertThat(
                    jdbc.queryForObject<Int>(
                        "select count(*) from chart_window_feature_fixed_12",
                        Int::class.java
                    )
                ).isEqualTo(1)
                Assertions.assertThat(
                    jdbc.queryForObject<Int>(
                        "select count(*) from chart_window_feature_fixed_24",
                        Int::class.java
                    )
                ).isEqualTo(1)

                Assertions.assertThatThrownBy(ThrowingCallable {
                    coordinator.replaceAll(
                        java.util.List.of<ChartWindowFeatureReplacement>(
                            replacement(12, 3.0),
                            replacement(24, -1.0)
                        )
                    )
                })
                    .isInstanceOf(DataIntegrityViolationException::class.java)
                Assertions.assertThat(commits.get()).isEqualTo(2)
                Assertions.assertThat(rollbacks.get()).isEqualTo(1)
                Assertions.assertThat(
                    jdbc.queryForObject<Double>(
                        "select price_change_pct from chart_window_feature_fixed_12",
                        Double::class.java
                    )
                ).isEqualTo(1.0)
                Assertions.assertThat(
                    jdbc.queryForObject<Double>(
                        "select price_change_pct from chart_window_feature_fixed_24",
                        Double::class.java
                    )
                ).isEqualTo(2.0)
                // The gate is reusable after rollback, and both ranges commit together on retry.
                Assertions.assertThat(
                    coordinator.replaceAll(
                        java.util.List.of<ChartWindowFeatureReplacement>(
                            replacement(
                                12,
                                3.0
                            ), replacement(24, 4.0)
                        )
                    )
                ).isEqualTo(4)
                Assertions.assertThat(commits.get()).isEqualTo(3)

                val bulkWriter =
                    transactional<ChartWindowFeatureBulkWriter?>(ChartWindowFeatureBulkWriter(rangeWriter), manager)!!
                Assertions.assertThat<Long?>(
                    bulkWriter.replaceAll(
                        java.util.List.of<MutableList<ChartWindowFeatureReplacement>?>(
                            java.util.List.of<ChartWindowFeatureReplacement>(replacement(12, 5.0)),
                            java.util.List.of<ChartWindowFeatureReplacement>(replacement(24, 6.0))
                        ), 100
                    )
                )
                    .containsExactly(2L, 2L)
                Assertions.assertThat(commits.get()).isEqualTo(4)
                Assertions.assertThatThrownBy(ThrowingCallable {
                    bulkWriter.replaceAll(
                        java.util.List.of<MutableList<ChartWindowFeatureReplacement>?>(
                            java.util.List.of<ChartWindowFeatureReplacement>(
                                replacement(12, 7.0)
                            ), java.util.List.of<ChartWindowFeatureReplacement>(replacement(24, -1.0))
                        ), 100
                    )
                })
                    .isInstanceOf(DataIntegrityViolationException::class.java)
                Assertions.assertThat(commits.get()).isEqualTo(4)
                Assertions.assertThat(rollbacks.get()).isEqualTo(2)
                Assertions.assertThat(
                    jdbc.queryForObject<Double>(
                        "select price_change_pct from chart_window_feature_fixed_12",
                        Double::class.java
                    )
                ).isEqualTo(5.0)
                Assertions.assertThat(
                    jdbc.queryForObject<Double>(
                        "select price_change_pct from chart_window_feature_fixed_24",
                        Double::class.java
                    )
                ).isEqualTo(6.0)
                Assertions.assertThatThrownBy(ThrowingCallable {
                    bulkWriter.replaceAll(
                        java.util.List.of<MutableList<ChartWindowFeatureReplacement>?>(
                            java.util.List.of<ChartWindowFeatureReplacement>(
                                replacement(12, 7.0)
                            ), java.util.List.of<ChartWindowFeatureReplacement>(replacement(12, 8.0))
                        ), 100
                    )
                })
                    .isInstanceOf(IllegalArgumentException::class.java)
                Assertions.assertThat(
                    jdbc.queryForObject<Double>(
                        "select price_change_pct from chart_window_feature_fixed_12",
                        Double::class.java
                    )
                ).isEqualTo(5.0)

                val many = LongStream.range(100, 301)
                    .mapToObj<MutableList<ChartWindowFeatureReplacement>?>(LongFunction { id: Long ->
                        java.util.List.of<ChartWindowFeatureReplacement>(
                            replacementForSymbol(12, id, id.toDouble())
                        )
                    }).toList()
                insertStatements.set(0)
                val priorCommits = commits.get()
                Assertions.assertThat<Long?>(bulkWriter.replaceAll(many, 100))
                    .allMatch(Predicate { count: Long -> count == 1L }).hasSize(201)
                Assertions.assertThat(insertStatements.get()).isEqualTo(3)
                Assertions.assertThat(commits.get()).isEqualTo(priorCommits + 1)
                Assertions.assertThat(
                    jdbc.queryForObject<Int>(
                        "select count(*) from chart_window_feature_fixed_12 where market_symbol_id between 100 and 300 and price_change_pct=market_symbol_id and embedding='[1,2,3]'::vector",
                        Int::class.java
                    )
                ).isEqualTo(201)
                Assertions.assertThat(
                    jdbc.queryForObject<Int>(
                        "select count(*) from chart_window_price_feature_v2_12 where market_symbol_id between 100 and 300 and price_embedding='[1]'::vector",
                        Int::class.java
                    )
                ).isEqualTo(201)

                val skipTarget = ChartWindowFeatureSymbolWriter(rangeWriter)
                ReflectionTestUtils.setField(skipTarget, "skipEmptyDeletes", true)
                val skipWriter = transactional<ChartWindowFeatureSymbolWriter?>(skipTarget, manager)!!
                val fresh = replacementForSymbol(12, 500, 8.0)
                val empty = rangeWriter.inspectRange(
                    12,
                    500,
                    "1h",
                    "chart-window-v1",
                    fresh.targetRange!!,
                    mutableListOf<ChartWindowFeatureKey>()
                )
                Assertions.assertThat(empty.empty).isTrue()
                deleteStatements.set(0)
                Assertions.assertThat(
                    skipWriter.replaceAll(
                        java.util.List.of<ChartWindowFeatureReplacement>(
                            ChartWindowFeatureReplacement(
                                12,
                                500,
                                "1h",
                                "chart-window-v1",
                                fresh.targetRange,
                                fresh.rows,
                                true
                            )
                        )
                    )
                ).isEqualTo(1)
                Assertions.assertThat(deleteStatements.get()).isZero()
                val existing = rangeWriter.inspectRange(
                    12,
                    500,
                    "1h",
                    "chart-window-v1",
                    fresh.targetRange,
                    mutableListOf<ChartWindowFeatureKey>()
                )
                Assertions.assertThat(existing.empty).isFalse()
                Assertions.assertThat(existing.matches).isFalse()
                Assertions.assertThat(
                    skipWriter.replaceAll(
                        java.util.List.of<ChartWindowFeatureReplacement>(
                            replacementForSymbol(
                                12,
                                500,
                                9.0
                            )
                        )
                    )
                ).isEqualTo(2)
                Assertions.assertThat(deleteStatements.get()).isEqualTo(1)
                Assertions.assertThat(
                    jdbc.queryForObject<Double>(
                        "select price_change_pct from chart_window_feature_fixed_12 where market_symbol_id=500",
                        Double::class.java
                    )
                ).isEqualTo(9.0)
            }
        }
    }

    @kotlin.Throws(SQLException::class)
    private fun isolatedSchema(connection: Connection): AutoCloseable {
        val schema = "feature_writer_" + UUID.randomUUID().toString().replace("-", "")
        connection.createStatement().use { statement ->
            statement.execute("create schema " + schema)
            statement.execute("set search_path to " + schema + ", public")
        }
        return AutoCloseable {
            connection.createStatement().use { statement ->
                statement.execute("set search_path to public")
                statement.execute("drop schema " + schema + " cascade")
            }
        }
    }

    private fun <T> transactional(target: T?, manager: DataSourceTransactionManager?): T {
        val factory = ProxyFactory(target!!)
        factory.setProxyTargetClass(true)
        val advice = TransactionInterceptor()
        advice.setTransactionManager(manager)
        advice.setTransactionAttributeSource(AnnotationTransactionAttributeSource())
        factory.addAdvice(advice)
        return factory.getProxy() as T
    }

    private fun replacement(size: Int, change: Double): ChartWindowFeatureReplacement {
        return replacementForSymbol(size, 1, change)
    }

    private fun replacementForSymbol(size: Int, symbolId: Long, change: Double): ChartWindowFeatureReplacement {
        val start = Instant.parse("2026-08-06T00:00:00Z")
        val end = start.plusSeconds(86400)
        val row = ChartWindowFeatureRow(
            symbolId, "BINANCE", "SPOT", "BENCHMARK", "1h", size,
            start, end.minusSeconds(1), "chart-window-v1", "[1,2,3]", change, 1.0,
            BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, 1.0, 1.0
        )
        return ChartWindowFeatureReplacement(
            size, symbolId, "1h", "chart-window-v1",
            ChartWindowFeatureTargetRange(start, end, end, true), java.util.List.of<ChartWindowFeatureRow>(row)
        )
    }
}
