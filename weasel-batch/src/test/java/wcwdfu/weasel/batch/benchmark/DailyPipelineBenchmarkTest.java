package wcwdfu.weasel.batch.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.batch.binance.daily.execution.DailyMarketDataPipelineService;
import wcwdfu.weasel.batch.search.feature.generation.FeatureWriteWitness;

/** Opt-in benchmark that commits a previously unprocessed day to a local development database. */
@Tag("large")
@EnabledIfEnvironmentVariable(named = "WEASEL_DAILY_BENCHMARK", matches = "true")
@SpringBootTest(properties = {
    "binance.ingestion.enabled=false", "spring.flyway.enabled=false",
    "spring.jpa.hibernate.ddl-auto=none", "daily-symbol-worker-count=${BENCHMARK_WORKERS:8}",
    "target-day=${BENCHMARK_DAY}", "spring.datasource.hikari.maximum-pool-size=10"
})
@Import(DailyPipelineBenchmarkTest.TimingConfiguration.class)
class DailyPipelineBenchmarkTest {
    @Autowired private DailyMarketDataPipelineService pipeline;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Environment environment;

    @Test
    void measureUnprocessedDayOnLocalDevelopmentDatabase() throws Exception {
        assertThat(jdbc.queryForObject("select current_database()", String.class))
            .isEqualTo(System.getenv("BENCHMARK_DATABASE"));
        assertThat(jdbc.queryForObject("select host(inet_server_addr())", String.class))
            .isIn("127.0.0.1", "::1");
        var request = DailyMarketDataPipelineRequest.from(environment);
        Instant start = request.sourceCheckRequest().targetDay().atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant end = start.plusSeconds(86400);
        assertThat(jdbc.queryForObject("""
            select count(*) from kline_candle where open_time >= ? and open_time < ?
              and interval_code in ('5m', '1h', '1d')
            """, Long.class, Timestamp.from(start), Timestamp.from(end))).isZero();
        Path output = Path.of(System.getenv("BENCHMARK_OUTPUT"));
        Files.createDirectories(output);
        Files.writeString(output.resolve("settings.txt"), "workers=" + environment.getProperty("daily-symbol-worker-count")
            + "\npool=10\nrewriteBatchedInserts=" + environment.getProperty("spring.datasource.hikari.data-source-properties.reWriteBatchedInserts", "false") + "\ntarget="
            + request.sourceCheckRequest().targetDay() + "\nvariant=" + System.getenv("BENCHMARK_VARIANT")
            + "\npostgres=" + jdbc.queryForObject("select version()", String.class)
            + "\nsourceBytes=" + jdbc.queryForObject("select pg_database_size(current_database())", Long.class));
        Files.writeString(output.resolve("settings.txt"), "\nfeatureWriteConcurrency="
            + environment.getProperty("binance.feature.write-concurrency")
            + "\nsharedBuffers=" + jdbc.queryForObject("show shared_buffers", String.class)
            + "\nmaxWalSize=" + jdbc.queryForObject("show max_wal_size", String.class),
            java.nio.file.StandardOpenOption.APPEND);
        Files.writeString(output.resolve("settings.txt"), "\ntransactionScope="
            + System.getenv().getOrDefault("BENCHMARK_TRANSACTION_SCOPE", "symbol")
            + "\npostmasterStarted=" + jdbc.queryForObject("select pg_postmaster_start_time()::text", String.class),
            java.nio.file.StandardOpenOption.APPEND);
        Files.writeString(output.resolve("settings.txt"), "\nwalCompression=" + jdbc.queryForObject("show wal_compression", String.class)
            + "\ngroupedInserts=" + environment.getProperty("binance.feature.grouped-inserts", "true")
            + "\nskipEmptyDeletes=" + environment.getProperty("binance.feature.skip-empty-deletes", "false"),
            java.nio.file.StandardOpenOption.APPEND);
        Timings.clear();
        FeatureWriteWitness.clear();
        Files.writeString(output.resolve("db-before.json"), dbCounters());
        var reporter = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        reporter.scheduleAtFixedRate(() -> {
            try {
                Files.writeString(output.resolve("progress.csv"), Timings.csv());
            } catch (java.io.IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        }, 10, 10, java.util.concurrent.TimeUnit.SECONDS);
        long started = System.nanoTime();
        try {
            var result = pipeline.run(request);
            long elapsed = System.nanoTime() - started;
            Files.writeString(output.resolve("result.txt"), "wallSeconds=" + elapsed / 1e9 + "\n" + result + "\n");
            assertThat(result.failedSymbolCount()).isZero();
            assertThat(result.retryExhaustedSymbolCount()).isZero();
            assertThat(result.completedSymbolCount()).isPositive();
        } finally {
            reporter.shutdownNow();
            Files.writeString(output.resolve("timings.csv"), Timings.csv());
        }
        Files.writeString(output.resolve("db-after.json"), dbCounters());
        long verified = FeatureWriteWitness.assertPersisted(jdbc, start, end);
        Files.writeString(output.resolve("all-vector-verification.txt"), "verifiedPersistedVectors=" + verified + "\n");
        List<String> fingerprints = new ArrayList<>(List.of("table,rows,sha256"));
        fingerprints.add(fingerprint("kline_candle", """
            (open_time >= '%s' and open_time < '%s') or
            (interval_code in ('3d','1w','1M','1y') and open_time >= '%s' and open_time < '%s')
            """.formatted(start, end, request.sourceCheckRequest().targetDay().withDayOfYear(1).minusDays(7), end),
            "market_symbol_id,interval_code,open_time", Set.of("created_at", "updated_at", "source_file_id")));
        for (String table : jdbc.queryForList("""
            select c.relname from pg_class c join pg_namespace n on n.oid=c.relnamespace
            where n.nspname='public' and c.relkind='p' and c.relname ~ '^chart_window_feature_fixed_[0-9]+$'
            order by c.relname
            """, String.class)) {
            fingerprints.add(fingerprint(table, "window_end_time > '%s' and window_end_time <= '%s'".formatted(start, end),
                "market_symbol_id,interval_code,window_start_time,feature_version", Set.of("id", "created_at", "updated_at")));
        }
        Files.write(output.resolve("fingerprints.csv"), fingerprints);
    }

    private String fingerprint(String table, String predicate, String order, Set<String> excluded) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        String removal = String.join("", excluded.stream().sorted().map(key -> " - '" + key + "'").toList());
        long[] count = {0};
        jdbc.query("select (to_jsonb(t)" + removal + ")::text from " + table
            + " t where " + predicate + " order by " + order, (RowCallbackHandler) rs -> {
                digest.update(rs.getString(1).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
                count[0]++;
            });
        return table + "," + count[0] + "," + HexFormat.of().formatHex(digest.digest());
    }

    private String dbCounters() {
        return jdbc.queryForObject("""
            select jsonb_build_object('observed_at',clock_timestamp(),'wal',(select to_jsonb(w) from pg_stat_wal w),
                'database',(select to_jsonb(d) from pg_stat_database d where datname=current_database()))::text
            """, String.class);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TimingConfiguration {
        @Bean
        static BeanPostProcessor benchmarkTimers() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    String type = AopUtils.getTargetClass(bean).getSimpleName();
                    if (type.equals("JdbcTemplate")) {
                        var sqlProxy = new ProxyFactory(bean);
                        sqlProxy.setProxyTargetClass(true);
                        sqlProxy.addAdvice((MethodInterceptor) invocation -> {
                            Object[] args = invocation.getArguments();
                            String sql = args.length > 0 && args[0] instanceof String text ? text.stripLeading().toLowerCase(Locale.ROOT) : "";
                            String stage = sql.startsWith("delete from chart_window_feature") ? "VectorSql.delete"
                                : sql.startsWith("insert into chart_window_feature") ? "VectorSql.insert" : null;
                            if (stage == null) return invocation.proceed();
                            long[] frame = Timings.enter();
                            try {
                                Object result = invocation.proceed();
                                if (result instanceof Integer rows) Timings.count(stage + ".affectedRows", rows);
                                if (result instanceof int[] rows) Timings.count(stage + ".submittedRows", rows.length);
                                return result;
                            } finally { Timings.exit(stage, frame); }
                        });
                        return sqlProxy.getProxy();
                    }
                    if (!Timings.METHODS.containsKey(type)) return bean;
                    MethodInterceptor interceptor = invocation -> {
                        String method = invocation.getMethod().getName();
                        if (!Timings.METHODS.get(type).contains(method)) return invocation.proceed();
                        if (type.equals("ChartWindowFeatureWriter") && (method.equals("replaceAll") || method.equals("writeAll"))) {
                            Object[] args = invocation.getArguments();
                            FeatureWriteWitness.capture((Integer) args[0], (List<?>) args[args.length - 1]);
                        }
                        long[] frame = Timings.enter();
                        try {
                            return invocation.proceed();
                        } finally {
                            Timings.exit(type + "." + (method.equals("inspectRange") ? "containsExactly" : method), frame);
                        }
                    };
                    if (bean instanceof Advised advised) {
                        advised.addAdvice(0, interceptor);
                        String transactionWriter = switch (System.getenv().getOrDefault("BENCHMARK_TRANSACTION_SCOPE", "symbol")) {
                            case "range" -> "ChartWindowFeatureWriter";
                            case "bulk" -> "ChartWindowFeatureBulkWriter";
                            default -> "ChartWindowFeatureSymbolWriter";
                        };
                        if (type.equals(transactionWriter)) {
                            // Append inside the transaction advisor, observing actual transaction completion.
                            advised.addAdvice((MethodInterceptor) invocation -> {
                                if (!invocation.getMethod().getName().equals("replaceAll")) return invocation.proceed();
                                if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                                    throw new IllegalStateException("Measured writer must run inside a transaction");
                                }
                                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                                    private long commitStarted;
                                    @Override public void beforeCommit(boolean readOnly) { commitStarted = System.nanoTime(); }
                                    @Override public void afterCompletion(int status) {
                                        String outcome = status == STATUS_COMMITTED ? "committed" : "rolledBack";
                                        Timings.record("FeatureTransaction." + outcome,
                                            commitStarted == 0 ? 0 : System.nanoTime() - commitStarted);
                                    }
                                });
                                return invocation.proceed();
                            });
                        }
                        return bean;
                    }
                    ProxyFactory factory = new ProxyFactory(bean);
                    factory.setProxyTargetClass(true);
                    factory.addAdvice(interceptor);
                    return factory.getProxy();
                }
            };
        }
    }

    static class Timings {
        static final Map<String, Set<String>> METHODS = Map.ofEntries(
            Map.entry("DailyMarketDataPipelineService", Set.of("run")),
            Map.entry("DailyKlineSourceReadinessService", Set.of("check")),
            Map.entry("DailyKlineSourceManifestService", Set.of("getOrCreate")),
            Map.entry("BinancePublicDataClient", Set.of("checkDailyKlineFile")),
            Map.entry("DailySymbolPipelineExecutor", Set.of("executeAll")),
            Map.entry("BinanceKlineIngestionService", Set.of("ingest")),
            Map.entry("BinanceZipDownloader", Set.of("download")),
            Map.entry("BinanceKlineZipParser", Set.of("parse")),
            Map.entry("BinanceKlineCandleValidator", Set.of("validate")),
            Map.entry("BinanceKlineCandleWriter", Set.of("upsertAll", "countBySourceFileId")),
            Map.entry("KlineCandleAggregationService", Set.of("aggregate")),
            Map.entry("ChartWindowFeatureGenerationService", Set.of("generate", "generateDeferred")),
            Map.entry("ChartWindowFeatureCalculator", Set.of("calculate")),
            Map.entry("ChartWindowFeatureWriter", Set.of("inspectRange", "replaceAll", "writeAll")),
            Map.entry("ChartWindowFeatureSymbolWriter", Set.of("replaceAll")),
            Map.entry("ChartWindowFeatureBulkWriter", Set.of("replaceAll")),
            Map.entry("ChartWindowFeatureWriteCoordinator", Set.of("replaceAll")),
            Map.entry("DailyMarketDataSymbolRunStateService", Set.of("claim", "completeIngestion", "completeAggregation", "completeFeatures"))
        );
        private static final Map<String, Totals> TOTALS = new ConcurrentHashMap<>();
        private static final ThreadLocal<ArrayDeque<long[]>> STACK = ThreadLocal.withInitial(ArrayDeque::new);

        static void clear() { TOTALS.clear(); }
        static void count(String name, long count) { TOTALS.computeIfAbsent(name, ignored -> new Totals()).calls.add(count); }
        static void record(String name, long nanos) {
            Totals totals = TOTALS.computeIfAbsent(name, ignored -> new Totals());
            totals.calls.increment();
            totals.inclusive.add(nanos);
            totals.exclusive.add(nanos);
        }
        static long[] enter() {
            long[] frame = {System.nanoTime(), 0};
            STACK.get().push(frame);
            return frame;
        }
        static void exit(String name, long[] frame) {
            long elapsed = System.nanoTime() - frame[0];
            var stack = STACK.get();
            stack.pop();
            if (!stack.isEmpty()) stack.peek()[1] += elapsed;
            Totals totals = TOTALS.computeIfAbsent(name, ignored -> new Totals());
            totals.calls.increment();
            totals.inclusive.add(elapsed);
            totals.exclusive.add(elapsed - frame[1]);
        }
        static String csv() {
            StringBuilder csv = new StringBuilder("stage,calls,inclusiveSeconds,exclusiveSeconds\n");
            new TreeMap<>(TOTALS).forEach((name, totals) -> csv.append(String.format(Locale.ROOT,
                "%s,%d,%.6f,%.6f%n", name, totals.calls.sum(), totals.inclusive.sum() / 1e9, totals.exclusive.sum() / 1e9)));
            return csv.toString();
        }
        private static class Totals {
            final LongAdder calls = new LongAdder();
            final LongAdder inclusive = new LongAdder();
            final LongAdder exclusive = new LongAdder();
        }
    }
}
