package wcwdfu.weasel.batch.benchmark

import java.util.ArrayDeque
import java.util.ArrayList
import java.util.HexFormat
import java.util.Locale
import java.util.TreeMap

import org.aopalliance.intercept.MethodInterceptor
import org.aopalliance.intercept.MethodInvocation
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.aop.framework.Advised
import org.springframework.aop.framework.ProxyFactory
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest
import wcwdfu.weasel.batch.binance.daily.execution.DailyMarketDataPipelineService
import wcwdfu.weasel.batch.search.feature.generation.FeatureWriteWitness
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.ZoneOffset
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.LongAdder
import java.util.function.Supplier

/** Opt-in benchmark that commits a previously unprocessed day to a local development database.  */
@Tag("large")
@EnabledIfEnvironmentVariable(named = "WEASEL_DAILY_BENCHMARK", matches = "true")
@SpringBootTest(
    properties = ["binance.ingestion.enabled=false", "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none", "daily-symbol-worker-count=\${BENCHMARK_WORKERS:8}", "target-day=\${BENCHMARK_DAY}", "spring.datasource.hikari.maximum-pool-size=10"
    ]
)
@Import(DailyPipelineBenchmarkTest.TimingConfiguration::class)
class DailyPipelineBenchmarkTest {
    @Autowired
    private lateinit var pipeline: DailyMarketDataPipelineService

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var environment: Environment

    @Test
    @kotlin.Throws(Exception::class)
    fun measureUnprocessedDayOnLocalDevelopmentDatabase() {
        Assertions.assertThat(jdbc.queryForObject<String>("select current_database()", String::class.java))
            .isEqualTo(System.getenv("BENCHMARK_DATABASE"))
        Assertions.assertThat(jdbc.queryForObject<String>("select host(inet_server_addr())", String::class.java))
            .isIn("127.0.0.1", "::1")
        val request = DailyMarketDataPipelineRequest.from(environment)
        val start = request.sourceCheckRequest!!.targetDay!!.atStartOfDay().toInstant(ZoneOffset.UTC)
        val end = start.plusSeconds(86400)
        Assertions.assertThat(
            jdbc.queryForObject<Long>(
                """select count(*) from kline_candle where open_time >= ? and open_time < ?
  and interval_code in ('5m', '1h', '1d')""", Long::class.java, Timestamp.from(start), Timestamp.from(end)
            )
        ).isZero()
        val output = Path.of(System.getenv("BENCHMARK_OUTPUT"))
        Files.createDirectories(output)
        Files.writeString(
            output.resolve("settings.txt"), ("workers=" + environment.getProperty("daily-symbol-worker-count")
                    + "\npool=10\nrewriteBatchedInserts=" + environment.getProperty(
                "spring.datasource.hikari.data-source-properties.reWriteBatchedInserts",
                "false"
            ) + "\ntarget="
                    + request.sourceCheckRequest.targetDay + "\nvariant=" + System.getenv("BENCHMARK_VARIANT")
                    + "\npostgres=" + jdbc.queryForObject<String>("select version()", String::class.java)
                    + "\nsourceBytes=" + jdbc.queryForObject<Long>(
                "select pg_database_size(current_database())",
                Long::class.java
            ))
        )
        Files.writeString(
            output.resolve("settings.txt"), ("\nfeatureWriteConcurrency="
                    + environment.getProperty("binance.feature.write-concurrency")
                    + "\nsharedBuffers=" + jdbc.queryForObject<String>("show shared_buffers", String::class.java)
                    + "\nmaxWalSize=" + jdbc.queryForObject<String>("show max_wal_size", String::class.java)),
            StandardOpenOption.APPEND
        )
        Files.writeString(
            output.resolve("settings.txt"), ("\ntransactionScope="
                    + System.getenv().getOrDefault("BENCHMARK_TRANSACTION_SCOPE", "symbol")
                    + "\npostmasterStarted=" + jdbc.queryForObject<String>(
                "select pg_postmaster_start_time()::text",
                String::class.java
            )),
            StandardOpenOption.APPEND
        )
        Files.writeString(
            output.resolve("settings.txt"),
            ("\nwalCompression=" + jdbc.queryForObject<String>("show wal_compression", String::class.java)
                    + "\ngroupedInserts=" + environment.getProperty("binance.feature.grouped-inserts", "true")
                    + "\nskipEmptyDeletes=" + environment.getProperty("binance.feature.skip-empty-deletes", "false")),
            StandardOpenOption.APPEND
        )
        Timings.clear()
        FeatureWriteWitness.clear()
        Files.writeString(output.resolve("db-before.json"), dbCounters())
        val reporter = Executors.newSingleThreadScheduledExecutor()
        reporter.scheduleAtFixedRate(Runnable {
            try { Files.writeString(output.resolve("progress.csv"), Timings.csv()) } catch (failure: IOException) {
                throw UncheckedIOException(failure)
            }
        }, 10, 10, TimeUnit.SECONDS)
        val started = System.nanoTime()
        try {
            val result = pipeline.run(request)
            val elapsed = System.nanoTime() - started
            Files.writeString(output.resolve("result.txt"), "wallSeconds=" + elapsed / 1e9 + "\n" + result + "\n")
            Assertions.assertThat(result!!.failedSymbolCount).isZero()
            Assertions.assertThat(result.retryExhaustedSymbolCount).isZero()
            Assertions.assertThat(result.completedSymbolCount).isPositive()
        } finally {
            reporter.shutdownNow()
            Files.writeString(output.resolve("timings.csv"), Timings.csv())
        }
        Files.writeString(output.resolve("db-after.json"), dbCounters())
        val verified = FeatureWriteWitness.assertPersisted(jdbc, start, end)
        Files.writeString(output.resolve("all-vector-verification.txt"), "verifiedPersistedVectors=" + verified + "\n")
        val fingerprints: MutableList<String> = ArrayList<String>(mutableListOf<String>("table,rows,sha256"))
        fingerprints.add(
            fingerprint(
                "kline_candle",
                """(open_time >= '%s' and open_time < '%s') or
(interval_code in ('3d','1w','1M','1y') and open_time >= '%s' and open_time < '%s')"""
                    .format(start, end, request.sourceCheckRequest.targetDay.withDayOfYear(1).minusDays(7), end),
                "market_symbol_id,interval_code,open_time",
                mutableSetOf<String>("created_at", "updated_at", "source_file_id")
            )
        )
        for (table in jdbc.queryForList<String>(
            """select c.relname from pg_class c join pg_namespace n on n.oid=c.relnamespace
where n.nspname='public' and c.relkind='p' and c.relname ~ '^chart_window_feature_fixed_[0-9]+${'$'}'
order by c.relname""", String::class.java
        )) {
            fingerprints.add(
                fingerprint(
                    table,
                    "window_end_time > '%s' and window_end_time <= '%s'".format(start, end),
                    "market_symbol_id,interval_code,window_start_time,feature_version",
                    mutableSetOf<String>("id", "created_at", "updated_at")
                )
            )
        }
        Files.write(output.resolve("fingerprints.csv"), fingerprints)
    }

    @kotlin.Throws(Exception::class)
    private fun fingerprint(table: String?, predicate: String?, order: String?, excluded: MutableSet<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val removal = java.lang.String.join(
            "",
            excluded.stream().sorted().map<kotlin.String> { key: kotlin.String? -> " - '" + key + "'" }.toList()
        )
        val count = longArrayOf(0)
        jdbc.query(
            ("select (to_jsonb(t)" + removal + ")::text from " + table
                    + " t where " + predicate + " order by " + order), RowCallbackHandler { rs: ResultSet ->
                digest.update(rs.getString(1).toByteArray(StandardCharsets.UTF_8))
                digest.update('\n'.code.toByte())
                count[0]++
            })
        return table + "," + count[0] + "," + HexFormat.of().formatHex(digest.digest())
    }

    private fun dbCounters(): kotlin.String? {
        return jdbc.queryForObject<kotlin.String>(
            """select jsonb_build_object('observed_at',clock_timestamp(),'wal',(select to_jsonb(w) from pg_stat_wal w),
    'database',(select to_jsonb(d) from pg_stat_database d where datname=current_database()))::text""", kotlin.String::class.java
        )
    }

    @TestConfiguration(proxyBeanMethods = false)
    class TimingConfiguration {
        @Bean
        fun benchmarkTimers(): BeanPostProcessor {
            return object : BeanPostProcessor {
                override fun postProcessAfterInitialization(bean: Any, beanName: kotlin.String): Any? {
                    val type = AopUtils.getTargetClass(bean).getSimpleName()
                    if (type == "JdbcTemplate") {
                        val sqlProxy = ProxyFactory(bean)
                        sqlProxy.setProxyTargetClass(true)
                        sqlProxy.addAdvice(MethodInterceptor { invocation: MethodInvocation ->
                            val args = invocation.getArguments()
                            val sql =
                                if (args.size > 0 && args[0] is kotlin.String) (args[0] as String).trimStart().lowercase() else ""
                            val stage = if (sql.startsWith("delete from chart_window_feature"))
                                "VectorSql.delete"
                            else
                                if (sql.startsWith("insert into chart_window_feature")) "VectorSql.insert" else null
                            if (stage == null) return@MethodInterceptor invocation.proceed()
                            val frame: LongArray = Timings.enter()
                            try {
                                val result = invocation.proceed()
                                if (result is Int) Timings.count(stage + ".affectedRows", result.toLong())
                                if (result is IntArray) Timings.count(stage + ".submittedRows", result.size.toLong())
                                return@MethodInterceptor result
                            } finally {
                                Timings.exit(stage, frame)
                            }
                        })
                        return sqlProxy.getProxy()
                    }
                    if (!Timings.METHODS.containsKey(type)) return bean
                    val interceptor = MethodInterceptor { invocation: MethodInvocation ->
                        val method = invocation.getMethod().getName()
                        if (!Timings.METHODS.get(type)!!
                                .contains(method)
                        ) return@MethodInterceptor invocation.proceed()
                        if (type == "ChartWindowFeatureWriter" && (method == "replaceAll" || method == "writeAll")) {
                            val args = invocation.getArguments()
                            FeatureWriteWitness.capture((args[0] as Int?)!!, args[args.size - 1] as MutableList<*>)
                        }
                        val frame: LongArray = Timings.enter()
                        try { return@MethodInterceptor invocation.proceed() } finally {
                            Timings.exit(
                                type + "." + (if (method == "inspectRange") "containsExactly" else method),
                                frame
                            )
                        }
                    }
                    if (bean is Advised) {
                        bean.addAdvice(0, interceptor)
                        val transactionWriter =
                            when (System.getenv().getOrDefault("BENCHMARK_TRANSACTION_SCOPE", "symbol")) {
                                "range" -> "ChartWindowFeatureWriter"
                                "bulk" -> "ChartWindowFeatureBulkWriter"
                                else -> "ChartWindowFeatureSymbolWriter"
                            }
                        if (type == transactionWriter) {
                            // Append inside the transaction advisor, observing actual transaction completion.
                            bean.addAdvice(MethodInterceptor { invocation: MethodInvocation ->
                                if (invocation.getMethod()
                                        .getName() != "replaceAll"
                                ) return@MethodInterceptor invocation.proceed()
                                check(TransactionSynchronizationManager.isActualTransactionActive()) { "Measured writer must run inside a transaction" }
                                TransactionSynchronizationManager.registerSynchronization(object :
                                    TransactionSynchronization {
                                    private var commitStarted: Long = 0
                                    override fun beforeCommit(readOnly: Boolean) { commitStarted = System.nanoTime() }

                                    override fun afterCompletion(status: Int) {
                                        val outcome =
                                            if (status == TransactionSynchronization.STATUS_COMMITTED) "committed" else "rolledBack"
                                        Timings.record(
                                            "FeatureTransaction." + outcome,
                                            if (commitStarted == 0L) 0 else System.nanoTime() - commitStarted
                                        )
                                    }
                                })
                                invocation.proceed()
                            })
                        }
                        return bean
                    }
                    val factory = ProxyFactory(bean)
                    factory.setProxyTargetClass(true)
                    factory.addAdvice(interceptor)
                    return factory.getProxy()
                }
            }
        }
    }

    object Timings {
        val METHODS: MutableMap<kotlin.String, MutableSet<kotlin.String>> =
            java.util.Map.ofEntries<kotlin.String?, MutableSet<kotlin.String>?>(
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "DailyMarketDataPipelineService",
                    mutableSetOf<kotlin.String>("run")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "DailyKlineSourceReadinessService",
                    mutableSetOf<kotlin.String>("check")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "DailyKlineSourceManifestService",
                    mutableSetOf<kotlin.String>("getOrCreate")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "BinancePublicDataClient",
                    mutableSetOf<kotlin.String>("checkDailyKlineFile")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "DailySymbolPipelineExecutor",
                    mutableSetOf<kotlin.String>("executeAll")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "BinanceKlineIngestionService",
                    mutableSetOf<kotlin.String>("ingest")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "BinanceZipDownloader",
                    mutableSetOf<kotlin.String>("download")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "BinanceKlineZipParser",
                    mutableSetOf<kotlin.String>("parse")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "BinanceKlineCandleValidator",
                    mutableSetOf<kotlin.String>("validate")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "BinanceKlineCandleWriter",
                    mutableSetOf<kotlin.String>("upsertAll", "countBySourceFileId")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "KlineCandleAggregationService",
                    mutableSetOf<kotlin.String>("aggregate")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "ChartWindowFeatureGenerationService",
                    mutableSetOf<kotlin.String>("generate", "generateDeferred")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "ChartWindowFeatureCalculator",
                    mutableSetOf<kotlin.String>("calculate")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "ChartWindowFeatureWriter",
                    mutableSetOf<kotlin.String>("inspectRange", "replaceAll", "writeAll")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "ChartWindowFeatureSymbolWriter",
                    mutableSetOf<kotlin.String>("replaceAll")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "ChartWindowFeatureBulkWriter",
                    mutableSetOf<kotlin.String>("replaceAll")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "ChartWindowFeatureWriteCoordinator",
                    mutableSetOf<kotlin.String>("replaceAll")
                ),
                java.util.Map.entry<kotlin.String?, MutableSet<kotlin.String>?>(
                    "DailyMarketDataSymbolRunStateService",
                    mutableSetOf<kotlin.String>(
                        "claim",
                        "completeIngestion",
                        "completeAggregation",
                        "completeFeatures"
                    )
                )
            )
        private val TOTALS: MutableMap<kotlin.String, Totals> = ConcurrentHashMap<kotlin.String, Totals>()
        private val STACK: ThreadLocal<ArrayDeque<LongArray?>> = ThreadLocal.withInitial<ArrayDeque<LongArray?>?>(
            Supplier { ArrayDeque() })

        fun clear() { TOTALS.clear() }

        fun count(name: kotlin.String?, count: Long) {
            TOTALS.computeIfAbsent(name!!) { ignored: kotlin.String? -> Totals() }.calls.add(count)
        }

        fun record(name: kotlin.String?, nanos: Long) {
            val totals: Totals = TOTALS.computeIfAbsent(name!!) { ignored: kotlin.String? -> Totals() }
            totals.calls.increment()
            totals.inclusive.add(nanos)
            totals.exclusive.add(nanos)
        }

        fun enter(): LongArray {
            val frame = longArrayOf(System.nanoTime(), 0)
            STACK.get().push(frame)
            return frame
        }

        fun exit(name: kotlin.String?, frame: LongArray) {
            val elapsed = System.nanoTime() - frame[0]
            val stack: ArrayDeque<LongArray?> = STACK.get()
            stack.pop()
            if (!stack.isEmpty()) stack.peek()!![1] += elapsed
            val totals: Totals = TOTALS.computeIfAbsent(name!!) { ignored: kotlin.String? -> Totals() }
            totals.calls.increment()
            totals.inclusive.add(elapsed)
            totals.exclusive.add(elapsed - frame[1])
        }

        fun csv(): kotlin.String {
            val csv = StringBuilder("stage,calls,inclusiveSeconds,exclusiveSeconds\n")
            TreeMap<kotlin.String, Totals>(TOTALS).forEach { (name: kotlin.String?, totals: Totals?) ->
                csv.append(
                    kotlin.String.format(
                        Locale.ROOT,
                        "%s,%d,%.6f,%.6f%n",
                        name,
                        totals!!.calls.sum(),
                        totals.inclusive.sum() / 1e9,
                        totals.exclusive.sum() / 1e9
                    )
                )
            }
            return csv.toString()
        }

        private class Totals {
            val calls: LongAdder = LongAdder()
            val inclusive: LongAdder = LongAdder()
            val exclusive: LongAdder = LongAdder()
        }
    }
}
