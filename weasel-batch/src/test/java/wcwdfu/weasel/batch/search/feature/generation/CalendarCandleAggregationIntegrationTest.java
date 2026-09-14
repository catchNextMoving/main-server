package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService;
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager;
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Tag("medium")
class CalendarCandleAggregationIntegrationTest {

    private Connection connection;
    private JdbcTemplate jdbc;
    private KlineCandleAggregationService service;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(System.getenv("DB_LOCAL_URL"),
            System.getenv("DB_LOCAL_USERNAME"), System.getenv("DB_LOCAL_PASSWORD"));
        connection.setAutoCommit(false);
        String schema = "calendar_test_" + UUID.randomUUID().toString().replace("-", "");
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        jdbc.execute("create schema " + schema);
        jdbc.execute("set local search_path to " + schema);
        jdbc.execute("set local time zone 'America/New_York'");
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V2__create_market_data_tables.sql"));
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V35__add_calendar_candle_intervals.sql"));
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V36__consolidate_candle_trade_count.sql"));
        jdbc.execute("create table test_candles partition of kline_candle default");
        jdbc.update("""
            insert into market_symbol (id, exchange, market_type, symbol, quote_asset, status, created_at, updated_at)
            values (1, 'BINANCE', 'SPOT', 'BTCUSDT', 'USDT', 'TRADING', now(), now())
            """);
        KlineIntervalRepository intervals = mock(KlineIntervalRepository.class);
        when(intervals.findById(anyString())).thenAnswer(invocation -> Optional.ofNullable(jdbc.queryForObject(
            "select * from kline_interval where code = ?",
            (rs, row) -> new KlineInterval(rs.getString("code"), (Integer) rs.getObject("duration_minutes"), true),
            invocation.getArgument(0, String.class))));
        service = new KlineCandleAggregationService(new NamedParameterJdbcTemplate(jdbc), intervals);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection == null) return;
        try {
            connection.rollback();
        } finally {
            connection.close();
        }
    }

    @Test
    void weeklyCandleGrowsInPlaceAndBecomesCompleteWithoutDoubleCounting() {
        addDays("2024-12-30", 3);
        aggregate("2025-01-01", "2025-01-01", "1w");
        assertCandle("1w", "2024-12-30", 3, false);
        addDays("2025-01-02", 1);
        aggregate("2025-01-02", "2025-01-02", "1w");
        assertCandle("1w", "2024-12-30", 4, false);
        addDays("2025-01-03", 3);
        aggregate("2025-01-05", "2025-01-05", "1w");
        aggregate("2024-12-30", "2024-12-30", "1w");
        assertCandle("1w", "2024-12-30", 7, true);
        assertThat(jdbc.queryForObject("select count(*) from kline_candle where interval_code = '1w'", Integer.class))
            .isEqualTo(1);
        assertThat(candle("1w", "2024-12-30").get("close_time"))
            .isEqualTo(Timestamp.from(Instant.parse("2025-01-05T23:59:59.999999Z")));
    }

    @ParameterizedTest
    @CsvSource({"2024-02-01,29", "2025-02-01,28", "2025-04-01,30", "2025-12-01,31"})
    void monthLengthComesFromTheCalendar(String firstDay, int days) {
        addDays(firstDay, days - 1);
        aggregate(firstDay, firstDay, "1M");
        assertCandle("1M", firstDay, days - 1, false);
        addDays(LocalDate.parse(firstDay).plusDays(days - 1).toString(), 1);
        aggregate(firstDay, firstDay, "1M");
        assertCandle("1M", firstDay, days, true);
        assertThat(candle("1M", firstDay).get("trade_count")).isEqualTo(days * 100_000_000L);
    }

    @Test
    void yearlyBackfillReadsTheWholeYearAndRepairsAnOlderMissingDay() {
        addDays("2024-01-01", 366);
        jdbc.update("delete from kline_candle where open_time = ?", timestamp("2024-06-12"));
        aggregate("2024-09-01", "2024-09-30", "1y");
        assertCandle("1y", "2024-01-01", 365, false);
        addDays("2024-06-12", 1);
        aggregate("2024-06-12", "2024-06-12", "1y");
        assertCandle("1y", "2024-01-01", 366, true);
    }

    @Test
    void listingPartwayThroughPeriodStillProducesCandlesAndEmptyPeriodsDoNot() {
        addDays("2025-08-13", 2);
        service.aggregate(new KlineCandleAggregationRequest(List.of(), List.of(), List.of(),
            "1d", List.of("1w", "1M", "1y"), new BinancePeriodFilter(MarketDataPeriodType.DAILY,
                null, null, LocalDate.parse("2025-01-01"), LocalDate.parse("2025-12-31"))));
        assertCandle("1w", "2025-08-11", 2, false);
        assertCandle("1M", "2025-08-01", 2, false);
        assertCandle("1y", "2025-01-01", 2, false);
        assertThat(jdbc.queryForObject("select count(*) from kline_candle where interval_code <> '1d'", Integer.class))
            .isEqualTo(3);
    }

    @Test
    void unfinishedDailyCandlesAreExcludedAndFixedThreeDayCandlesStillRequireAllDays() {
        addDays("2025-01-01", 3);
        jdbc.update("update kline_candle set is_complete = false where open_time = ?", timestamp("2025-01-03"));
        aggregate("2025-01-01", "2025-01-03", "3d", "1M");
        assertCandle("1M", "2025-01-01", 2, false);
        assertThat(jdbc.queryForObject("select count(*) from kline_candle where interval_code = '3d'", Integer.class))
            .isZero();
        jdbc.update("update kline_candle set is_complete = true where interval_code = '1d'");
        aggregate("2025-01-01", "2025-01-03", "3d");
        assertCandle("3d", "2025-01-01", 3, true);
    }

    @Test
    void backfillPreparesPartitionsBeforeTheFirstAvailableDailyCandle() {
        jdbc.execute("drop table test_candles");
        new KlineCandlePartitionManager(jdbc).ensureDailyDerivedPartitions(
            LocalDate.parse("2025-08-13"), LocalDate.parse("2025-08-14"));
        addDays("2025-08-13", 1);
        aggregate("2025-08-13", "2025-08-13", "1y");
        assertCandle("1y", "2025-01-01", 1, false);
    }

    private void addDays(String start, int days) {
        for (int index = 0; index < days; index++) {
            Instant open = LocalDate.parse(start).plusDays(index).atStartOfDay().toInstant(ZoneOffset.UTC);
            Instant close = open.plusSeconds(86400).minusNanos(1000);
            jdbc.update("""
                insert into kline_candle (
                    market_symbol_id, interval_code, open_time, close_time, source_open_time, source_close_time,
                    source_time_unit, open_price, high_price, low_price, close_price, volume,
                    quote_asset_volume, trade_count, created_at, updated_at
                ) values (1, '1d', ?, ?, ?, ?, 'MICROSECONDS', 10, 20, 5, 15, 100, 1000, 100000000, now(), now())
                """, Timestamp.from(open), Timestamp.from(close), open.getEpochSecond() * 1_000_000,
                close.getEpochSecond() * 1_000_000 + 999999);
        }
    }

    @Test
    void searchWindowsUseWeeklyCandlesOnlyAfterTheyAreComplete() {
        addDays("2024-01-01", 83);
        aggregate("2024-01-01", "2024-03-24", "1w");
        var writer = mock(ChartWindowFeatureWriter.class);
        when(writer.inspectRange(anyInt(), anyLong(), anyString(), anyString(), any(), anyList()))
            .thenReturn(new ChartWindowFeatureWriter.RangeState(false, true));
        var writeCoordinator = mock(ChartWindowFeatureWriteCoordinator.class);
        when(writeCoordinator.replaceAllMeasured(anyList())).thenReturn(ChartWindowFeatureWriteResult.EMPTY);
        var featureService = new ChartWindowFeatureGenerationService(new NamedParameterJdbcTemplate(jdbc),
            new ChartWindowFeatureCalculator(), writer, writeCoordinator);
        var request = new ChartWindowFeatureGenerationRequest(List.of(MarketType.SPOT), List.of("BTCUSDT"),
            List.of("USDT"), List.of("1w"), List.of(12), 1, "chart-window-v1",
            Instant.parse("2024-03-18T00:00:00Z"), Instant.parse("2024-03-25T00:00:00Z"));
        assertThat(featureService.generate(request).generatedWindowCount()).isZero();
        addDays("2024-03-24", 1);
        aggregate("2024-03-24", "2024-03-24", "1w");
        assertThat(featureService.generate(request).generatedWindowCount()).isEqualTo(1);
    }

    @Test
    void openAndCloseFollowTimeOrderWhileExtremaAndVolumesIncludeEveryDay() {
        addDays("2025-05-03", 1);
        addDays("2025-05-01", 2);
        jdbc.update("update kline_candle set open_price = 7 where open_time = ?", timestamp("2025-05-01"));
        jdbc.update("update kline_candle set high_price = 40, low_price = 2 where open_time = ?", timestamp("2025-05-02"));
        jdbc.update("update kline_candle set close_price = 30 where open_time = ?", timestamp("2025-05-03"));
        aggregate("2025-05-03", "2025-05-03", "1M");
        var row = candle("1M", "2025-05-01");
        assertThat(row.get("open_price").toString()).startsWith("7.");
        assertThat(row.get("close_price").toString()).startsWith("30.");
        assertThat(row.get("high_price").toString()).startsWith("40.");
        assertThat(row.get("low_price").toString()).startsWith("2.");
        assertThat(row.get("volume").toString()).startsWith("300.");
        assertThat(row.get("quote_asset_volume").toString()).startsWith("3000.");
    }

    @Test
    void aggregatesBigintCountsWithoutTruncationAndDoesNotDoubleCountOnRerun() {
        addDays("2025-05-01", 3);
        jdbc.update("update kline_candle set trade_count = 3000000000 where open_time = ?",
            timestamp("2025-05-01"));
        aggregate("2025-05-03", "2025-05-03", "1M");
        aggregate("2025-05-03", "2025-05-03", "1M");
        assertThat(candle("1M", "2025-05-01").get("trade_count")).isEqualTo(3_200_000_000L);
    }

    @Test
    void aggregationPreservesUnknownCountsAndDistinguishesZero() {
        addDays("2025-05-01", 3);
        jdbc.update("update kline_candle set trade_count = null");
        aggregate("2025-05-03", "2025-05-03", "1M");
        assertThat(candle("1M", "2025-05-01").get("trade_count")).isNull();
        jdbc.update("update kline_candle set trade_count = 0 where interval_code = '1d' and open_time = ?",
            timestamp("2025-05-01"));
        aggregate("2025-05-03", "2025-05-03", "1M");
        assertThat(candle("1M", "2025-05-01").get("trade_count")).isEqualTo(0L);
    }

    private void aggregate(String start, String end, String... intervals) {
        service.aggregate(new KlineCandleAggregationRequest(List.of(MarketType.SPOT), List.of("BTCUSDT"),
            List.of("USDT"), "1d", List.of(intervals),
            new BinancePeriodFilter(MarketDataPeriodType.DAILY, null, null, LocalDate.parse(start), LocalDate.parse(end))));
    }

    private Map<String, Object> candle(String interval, String open) {
        return jdbc.queryForMap("select * from kline_candle where interval_code = ? and open_time = ?",
            interval, timestamp(open));
    }

    private void assertCandle(String interval, String open, int days, boolean complete) {
        var row = candle(interval, open);
        assertThat(row.get("is_complete")).isEqualTo(complete);
        assertThat(row.get("volume").toString()).isEqualTo(days * 100 + ".000000000000000000");
        assertThat(row.get("open_price").toString()).isEqualTo("10.000000000000000000");
        assertThat(row.get("high_price").toString()).isEqualTo("20.000000000000000000");
        assertThat(row.get("low_price").toString()).isEqualTo("5.000000000000000000");
        assertThat(row.get("close_price").toString()).isEqualTo("15.000000000000000000");
    }

    private Timestamp timestamp(String date) {
        return Timestamp.from(LocalDate.parse(date).atStartOfDay().toInstant(ZoneOffset.UTC));
    }
}
