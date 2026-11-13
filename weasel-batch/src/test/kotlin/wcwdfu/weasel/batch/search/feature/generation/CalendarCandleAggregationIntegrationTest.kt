package wcwdfu.weasel.batch.search.feature.generation

import java.util.Optional
import java.util.UUID

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.springframework.jdbc.datasource.init.ScriptUtils
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureWriter.RangeState
import wcwdfu.weasel.market.candle.domain.KlineInterval
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.*

@Tag("medium")
class CalendarCandleAggregationIntegrationTest {
    private var connection: Connection? = null
    private var jdbc: JdbcTemplate? = null
    private var service: KlineCandleAggregationService? = null

    @BeforeEach
    @kotlin.Throws(Exception::class)
    fun setUp() {
        connection = DriverManager.getConnection(
            System.getenv("DB_LOCAL_URL"),
            System.getenv("DB_LOCAL_USERNAME"), System.getenv("DB_LOCAL_PASSWORD")
        )
        connection!!.setAutoCommit(false)
        val schema = "calendar_test_" + UUID.randomUUID().toString().replace("-", "")
        jdbc = JdbcTemplate(SingleConnectionDataSource(connection!!, true))
        jdbc!!.execute("create schema " + schema)
        jdbc!!.execute("set local search_path to " + schema)
        jdbc!!.execute("set local time zone 'America/New_York'")
        ScriptUtils.executeSqlScript(connection!!, ClassPathResource("db/migration/V2__create_market_data_tables.sql"))
        ScriptUtils.executeSqlScript(
            connection!!,
            ClassPathResource("db/migration/V35__add_calendar_candle_intervals.sql")
        )
        ScriptUtils.executeSqlScript(
            connection!!,
            ClassPathResource("db/migration/V36__consolidate_candle_trade_count.sql")
        )
        jdbc!!.execute("create table test_candles partition of kline_candle default")
        jdbc!!.update(
            """insert into market_symbol (id, exchange, market_type, symbol, quote_asset, status, created_at, updated_at)
values (1, 'BINANCE', 'SPOT', 'BTCUSDT', 'USDT', 'TRADING', now(), now())"""
        )
        val intervals: KlineIntervalRepository =
            Mockito.mock<KlineIntervalRepository>(KlineIntervalRepository::class.java)
        org.mockito.kotlin.whenever(intervals.findById(ArgumentMatchers.anyString()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                Optional.ofNullable<KlineInterval>(
                    jdbc!!.queryForObject<KlineInterval>(
                        "select * from kline_interval where code = ?",
                        RowMapper { rs: ResultSet?, row: Int ->
                            KlineInterval(
                                rs!!.getString("code"),
                                rs.getObject("duration_minutes") as Int?,
                                true
                            )
                        },
                        invocation.getArgument<String?>(0, String::class.java)
                    )
                )
            })
        service = KlineCandleAggregationService(NamedParameterJdbcTemplate(jdbc!!), intervals)
    }

    @AfterEach
    @kotlin.Throws(Exception::class)
    fun tearDown() {
        if (connection == null) return
        try { connection!!.rollback() } finally {
            connection!!.close()
        }
    }

    @Test
    fun weeklyCandleGrowsInPlaceAndBecomesCompleteWithoutDoubleCounting() {
        addDays("2024-12-30", 3)
        aggregate("2025-01-01", "2025-01-01", "1w")
        assertCandle("1w", "2024-12-30", 3, false)
        addDays("2025-01-02", 1)
        aggregate("2025-01-02", "2025-01-02", "1w")
        assertCandle("1w", "2024-12-30", 4, false)
        addDays("2025-01-03", 3)
        aggregate("2025-01-05", "2025-01-05", "1w")
        aggregate("2024-12-30", "2024-12-30", "1w")
        assertCandle("1w", "2024-12-30", 7, true)
        Assertions.assertThat(
            jdbc!!.queryForObject<Int>(
                "select count(*) from kline_candle where interval_code = '1w'",
                Int::class.java
            )
        )
            .isEqualTo(1)
        Assertions.assertThat<Any?>(candle("1w", "2024-12-30").get("close_time"))
            .isEqualTo(Timestamp.from(Instant.parse("2025-01-05T23:59:59.999999Z")))
    }

    @ParameterizedTest
    @CsvSource("2024-02-01,29", "2025-02-01,28", "2025-04-01,30", "2025-12-01,31")
    fun monthLengthComesFromTheCalendar(firstDay: String, days: Int) {
        addDays(firstDay, days - 1)
        aggregate(firstDay, firstDay, "1M")
        assertCandle("1M", firstDay, days - 1, false)
        addDays(LocalDate.parse(firstDay).plusDays((days - 1).toLong()).toString(), 1)
        aggregate(firstDay, firstDay, "1M")
        assertCandle("1M", firstDay, days, true)
        Assertions.assertThat<Any?>(candle("1M", firstDay).get("trade_count")).isEqualTo(days * 100000000L)
    }

    @Test
    fun yearlyBackfillReadsTheWholeYearAndRepairsAnOlderMissingDay() {
        addDays("2024-01-01", 366)
        jdbc!!.update("delete from kline_candle where open_time = ?", timestamp("2024-06-12"))
        aggregate("2024-09-01", "2024-09-30", "1y")
        assertCandle("1y", "2024-01-01", 365, false)
        addDays("2024-06-12", 1)
        aggregate("2024-06-12", "2024-06-12", "1y")
        assertCandle("1y", "2024-01-01", 366, true)
    }

    @Test
    fun listingPartwayThroughPeriodStillProducesCandlesAndEmptyPeriodsDoNot() {
        addDays("2025-08-13", 2)
        service!!.aggregate(
            KlineCandleAggregationRequest(
                mutableListOf<MarketType>(), mutableListOf<String>(), mutableListOf<String>(),
                "1d", mutableListOf<String>("1w", "1M", "1y"), BinancePeriodFilter(
                    MarketDataPeriodType.DAILY,
                    null, null, LocalDate.parse("2025-01-01"), LocalDate.parse("2025-12-31")
                )
            )
        )
        assertCandle("1w", "2025-08-11", 2, false)
        assertCandle("1M", "2025-08-01", 2, false)
        assertCandle("1y", "2025-01-01", 2, false)
        Assertions.assertThat(
            jdbc!!.queryForObject<Int>(
                "select count(*) from kline_candle where interval_code <> '1d'",
                Int::class.java
            )
        )
            .isEqualTo(3)
    }

    @Test
    fun unfinishedDailyCandlesAreExcludedAndFixedThreeDayCandlesStillRequireAllDays() {
        addDays("2025-01-01", 3)
        jdbc!!.update("update kline_candle set is_complete = false where open_time = ?", timestamp("2025-01-03"))
        aggregate("2025-01-01", "2025-01-03", "3d", "1M")
        assertCandle("1M", "2025-01-01", 2, false)
        Assertions.assertThat(
            jdbc!!.queryForObject<Int>(
                "select count(*) from kline_candle where interval_code = '3d'",
                Int::class.java
            )
        )
            .isZero()
        jdbc!!.update("update kline_candle set is_complete = true where interval_code = '1d'")
        aggregate("2025-01-01", "2025-01-03", "3d")
        assertCandle("3d", "2025-01-01", 3, true)
    }

    @Test
    fun backfillPreparesPartitionsBeforeTheFirstAvailableDailyCandle() {
        jdbc!!.execute("drop table test_candles")
        KlineCandlePartitionManager(jdbc!!).ensureDailyDerivedPartitions(
            LocalDate.parse("2025-08-13"), LocalDate.parse("2025-08-14")
        )
        addDays("2025-08-13", 1)
        aggregate("2025-08-13", "2025-08-13", "1y")
        assertCandle("1y", "2025-01-01", 1, false)
    }

    private fun addDays(start: String, days: Int) {
        for (index in 0..<days) {
            val open = LocalDate.parse(start).plusDays(index.toLong()).atStartOfDay().toInstant(ZoneOffset.UTC)
            val close = open.plusSeconds(86400).minusNanos(1000)
            jdbc!!.update(
                """insert into kline_candle (
    market_symbol_id, interval_code, open_time, close_time, source_open_time, source_close_time,
    source_time_unit, open_price, high_price, low_price, close_price, volume,
    quote_asset_volume, trade_count, created_at, updated_at
) values (1, '1d', ?, ?, ?, ?, 'MICROSECONDS', 10, 20, 5, 15, 100, 1000, 100000000, now(), now())""", Timestamp.from(open), Timestamp.from(close), open.getEpochSecond() * 1000000,
                close.getEpochSecond() * 1000000 + 999999
            )
        }
    }

    @Test
    fun searchWindowsUseWeeklyCandlesOnlyAfterTheyAreComplete() {
        addDays("2024-01-01", 83)
        aggregate("2024-01-01", "2024-03-24", "1w")
        val writer: ChartWindowFeatureWriter =
            Mockito.mock<ChartWindowFeatureWriter>(ChartWindowFeatureWriter::class.java)
        org.mockito.kotlin.whenever(
            writer.inspectRange(
                ArgumentMatchers.anyInt(),
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.anyOrNull<ChartWindowFeatureTargetRange>(),
                ArgumentMatchers.anyList<ChartWindowFeatureKey?>()
            )
        )
            .thenReturn(RangeState(false, true))
        val writeCoordinator: ChartWindowFeatureWriteCoordinator =
            Mockito.mock<ChartWindowFeatureWriteCoordinator>(ChartWindowFeatureWriteCoordinator::class.java)
        org.mockito.kotlin.whenever(writeCoordinator.replaceAllMeasured(ArgumentMatchers.anyList<ChartWindowFeatureReplacement?>()))
            .thenReturn(ChartWindowFeatureWriteResult.EMPTY)
        val featureService = ChartWindowFeatureGenerationService(
            NamedParameterJdbcTemplate(jdbc!!),
            ChartWindowFeatureCalculator(), writer, writeCoordinator
        )
        val request = ChartWindowFeatureGenerationRequest(
            java.util.List.of<MarketType>(MarketType.SPOT), mutableListOf<String>("BTCUSDT"),
            mutableListOf<String>("USDT"), mutableListOf<String>("1w"), mutableListOf<Int>(12), 1, "chart-window-v1",
            Instant.parse("2024-03-18T00:00:00Z"), Instant.parse("2024-03-25T00:00:00Z")
        )
        Assertions.assertThat(featureService.generate(request)!!.generatedWindowCount).isZero()
        addDays("2024-03-24", 1)
        aggregate("2024-03-24", "2024-03-24", "1w")
        Assertions.assertThat(featureService.generate(request)!!.generatedWindowCount).isEqualTo(1)
    }

    @Test
    fun openAndCloseFollowTimeOrderWhileExtremaAndVolumesIncludeEveryDay() {
        addDays("2025-05-03", 1)
        addDays("2025-05-01", 2)
        jdbc!!.update("update kline_candle set open_price = 7 where open_time = ?", timestamp("2025-05-01"))
        jdbc!!.update(
            "update kline_candle set high_price = 40, low_price = 2 where open_time = ?",
            timestamp("2025-05-02")
        )
        jdbc!!.update("update kline_candle set close_price = 30 where open_time = ?", timestamp("2025-05-03"))
        aggregate("2025-05-03", "2025-05-03", "1M")
        val row = candle("1M", "2025-05-01")
        Assertions.assertThat(row.get("open_price").toString()).startsWith("7.")
        Assertions.assertThat(row.get("close_price").toString()).startsWith("30.")
        Assertions.assertThat(row.get("high_price").toString()).startsWith("40.")
        Assertions.assertThat(row.get("low_price").toString()).startsWith("2.")
        Assertions.assertThat(row.get("volume").toString()).startsWith("300.")
        Assertions.assertThat(row.get("quote_asset_volume").toString()).startsWith("3000.")
    }

    @Test
    fun aggregatesBigintCountsWithoutTruncationAndDoesNotDoubleCountOnRerun() {
        addDays("2025-05-01", 3)
        jdbc!!.update(
            "update kline_candle set trade_count = 3000000000 where open_time = ?",
            timestamp("2025-05-01")
        )
        aggregate("2025-05-03", "2025-05-03", "1M")
        aggregate("2025-05-03", "2025-05-03", "1M")
        Assertions.assertThat<Any?>(candle("1M", "2025-05-01").get("trade_count")).isEqualTo(3200000000L)
    }

    @Test
    fun aggregationPreservesUnknownCountsAndDistinguishesZero() {
        addDays("2025-05-01", 3)
        jdbc!!.update("update kline_candle set trade_count = null")
        aggregate("2025-05-03", "2025-05-03", "1M")
        Assertions.assertThat<Any?>(candle("1M", "2025-05-01").get("trade_count")).isNull()
        jdbc!!.update(
            "update kline_candle set trade_count = 0 where interval_code = '1d' and open_time = ?",
            timestamp("2025-05-01")
        )
        aggregate("2025-05-03", "2025-05-03", "1M")
        Assertions.assertThat<Any?>(candle("1M", "2025-05-01").get("trade_count")).isEqualTo(0L)
    }

    private fun aggregate(start: String, end: String, vararg intervals: String?) {
        service!!.aggregate(
            KlineCandleAggregationRequest(
                java.util.List.of<MarketType>(MarketType.SPOT), mutableListOf<String>("BTCUSDT"),
                mutableListOf<String>("USDT"), "1d", java.util.List.of<String>(*intervals),
                BinancePeriodFilter(
                    MarketDataPeriodType.DAILY,
                    null,
                    null,
                    LocalDate.parse(start),
                    LocalDate.parse(end)
                )
            )
        )
    }

    private fun candle(interval: String?, open: String): MutableMap<String, Any?> {
        return jdbc!!.queryForMap(
            "select * from kline_candle where interval_code = ? and open_time = ?",
            interval, timestamp(open)
        )
    }

    private fun assertCandle(interval: String?, open: String, days: Int, complete: Boolean) {
        val row = candle(interval, open)
        Assertions.assertThat<Any?>(row.get("is_complete")).isEqualTo(complete)
        Assertions.assertThat(row.get("volume").toString()).isEqualTo((days * 100).toString() + ".000000000000000000")
        Assertions.assertThat(row.get("open_price").toString()).isEqualTo("10.000000000000000000")
        Assertions.assertThat(row.get("high_price").toString()).isEqualTo("20.000000000000000000")
        Assertions.assertThat(row.get("low_price").toString()).isEqualTo("5.000000000000000000")
        Assertions.assertThat(row.get("close_price").toString()).isEqualTo("15.000000000000000000")
    }

    private fun timestamp(date: String): Timestamp {
        return Timestamp.from(LocalDate.parse(date).atStartOfDay().toInstant(ZoneOffset.UTC))
    }
}
