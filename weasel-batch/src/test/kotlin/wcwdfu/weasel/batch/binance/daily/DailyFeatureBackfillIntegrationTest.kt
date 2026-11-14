package wcwdfu.weasel.batch.binance.daily

import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository

@Tag("medium")
@SpringBootTest(properties = ["binance.ingestion.enabled=false"])
@Transactional
class DailyFeatureBackfillIntegrationTest @Autowired constructor(
    private val service: ChartWindowFeatureGenerationService,
    private val symbols: MarketSymbolRepository,
    private val partitions: KlineCandlePartitionManager,
    private val jdbc: JdbcTemplate
) {
    @ParameterizedTest
    @ValueSource(strings = ["2024-01-01", "2024-01-29"])
    fun lateDayRepairsTrailingWindowsWithoutChangingUnrelatedWindows(firstDay: String) {
        val start = LocalDate.parse(firstDay)
        val symbol = fixture(start)
        for (offset in listOf(0L, 1L, 3L)) {
            addDay(symbol.id!!, start.plusDays(offset))
            service.generate(dailyRequest(symbol, start.plusDays(offset)))
        }
        val lateDay = start.plusDays(2)
        val outside = unrelatedRows(symbol.id!!, lateDay)

        addDay(symbol.id!!, lateDay)
        service.generate(dailyRequest(symbol, lateDay))

        for ((size, stride) in listOf(12 to 4, 24 to 8)) {
            val expected = (0..96 - size step stride).map { start.atStartOfDay().toInstant(ZoneOffset.UTC).plusSeconds(it * 3600L) }
            assertThat(keys(symbol.id!!, "chart_window_feature_fixed_$size")).containsExactlyElementsOf(expected)
            assertThat(keys(symbol.id!!, "chart_window_price_feature_v2_$size")).containsExactlyElementsOf(expected)
        }
        assertThat(unrelatedRows(symbol.id!!, lateDay)).isEqualTo(outside)
        val beforeRetry = allRows(symbol.id!!)
        val retry = service.generate(dailyRequest(symbol, lateDay))!!
        assertThat(retry.generatedWindowCount).isZero()
        assertThat(retry.affectedRowCount).isZero()
        assertThat(allRows(symbol.id!!)).isEqualTo(beforeRetry)
    }

    @ParameterizedTest
    @CsvSource(
        "1w,168,2024-07-01,2024-07-02",
        "1w,168,2024-07-01,2024-09-17",
        "3d,72,2023-12-31,2024-01-01",
        "3d,72,2023-12-31,2024-02-03"
    )
    fun unalignedDayIncludesFirstAndLastOverlappingCandleAndRetriesWithoutWriting(
        interval: String, hours: Int, firstDay: String, targetDay: String
    ) {
        val start = LocalDate.parse(firstDay)
        val symbol = fixture(start)
        partitions.ensureMonthlyPartitions(YearMonth.from(start), YearMonth.from(start.plusDays(hours / 24L * 12)))
        addCandles(symbol.id!!, start, interval, hours, 12)
        val request = dailyRequest(symbol, LocalDate.parse(targetDay), interval, "12")

        service.generate(request)

        val expected = start.atStartOfDay().toInstant(ZoneOffset.UTC)
        assertThat(keys(symbol.id!!, "chart_window_feature_fixed_12")).containsExactly(expected)
        assertThat(keys(symbol.id!!, "chart_window_price_feature_v2_12")).containsExactly(expected)
        val before = allRows(symbol.id!!)
        val retry = service.generate(request)!!
        assertThat(retry.generatedWindowCount).isZero()
        assertThat(retry.affectedRowCount).isZero()
        assertThat(retry.skippedWindowCount).isEqualTo(1)
        assertThat(allRows(symbol.id!!)).isEqualTo(before)
    }

    @Test
    fun dailyGenerationWithoutLaterCandlesMatchesBoundedGeneration() {
        val start = LocalDate.parse("2024-01-01")
        val symbol = fixture(start)
        addDay(symbol.id!!, start)
        service.generate(dailyRequest(symbol, start))
        assertThat(keys(symbol.id!!, "chart_window_feature_fixed_12")).hasSize(4)
        assertThat(keys(symbol.id!!, "chart_window_feature_fixed_24")).hasSize(1)
        val before = allRows(symbol.id!!)
        val bounded = ChartWindowFeatureGenerationRequest.from(MockEnvironment()
            .withProperty("target-day", start.toString())
            .withProperty("market-types", "SPOT")
            .withProperty("symbols", symbol.symbol!!)
            .withProperty("quote-assets", "USDT")
            .withProperty("intervals", "1h")
            .withProperty("window-sizes", "12,24"))

        val retry = service.generate(bounded)!!

        assertThat(retry.generatedWindowCount).isZero()
        assertThat(retry.affectedRowCount).isZero()
        assertThat(allRows(symbol.id!!)).isEqualTo(before)
    }

    @Test
    fun historicalMonthlyGenerationStillStopsAtRequestedMonthEnd() {
        val start = LocalDate.parse("2024-01-29")
        val symbol = fixture(start)
        repeat(4) { addDay(symbol.id!!, start.plusDays(it.toLong())) }
        val request = ChartWindowFeatureGenerationRequest.from(MockEnvironment()
            .withProperty("target-month", "2024-01")
            .withProperty("market-types", "SPOT")
            .withProperty("symbols", symbol.symbol!!)
            .withProperty("quote-assets", "USDT")
            .withProperty("intervals", "1h")
            .withProperty("window-sizes", "12,24"))

        service.generate(request)

        for ((size, stride) in listOf(12 to 4, 24 to 8)) {
            val expected = (0..72 - size step stride).map { start.atStartOfDay().toInstant(ZoneOffset.UTC).plusSeconds(it * 3600L) }
            assertThat(keys(symbol.id!!, "chart_window_feature_fixed_$size")).containsExactlyElementsOf(expected)
            assertThat(keys(symbol.id!!, "chart_window_price_feature_v2_$size")).containsExactlyElementsOf(expected)
        }
    }

    private fun fixture(start: LocalDate): MarketSymbol {
        partitions.ensureMonthlyPartitions(YearMonth.from(start), YearMonth.from(start.plusDays(4)))
        return symbols.saveAndFlush(MarketSymbol(
            Exchange.BINANCE, MarketType.SPOT, "QA${UUID.randomUUID().toString().replace("-", "").take(20).uppercase()}USDT",
            "QA", "USDT", MarketSymbolStatus.TRADING
        ))
    }

    private fun dailyRequest(symbol: MarketSymbol, day: LocalDate, interval: String = "1h", windows: String = "12,24"): ChartWindowFeatureGenerationRequest {
        return DailyMarketDataPipelineRequest.from(MockEnvironment()
            .withProperty("target-day", day.toString())
            .withProperty("market-types", "SPOT")
            .withProperty("symbols", symbol.symbol!!)
            .withProperty("feature-intervals", interval)
            .withProperty("feature-window-sizes", windows))
            .featureRequest(mutableListOf(symbol.symbol!!))
    }

    private fun addDay(symbolId: Long, day: LocalDate) { addCandles(symbolId, day, "1h", 1, 24) }

    private fun addCandles(symbolId: Long, day: LocalDate, interval: String, hours: Int, count: Int) {
        jdbc.update("""insert into kline_candle (
            market_symbol_id, interval_code, open_time, close_time, source_open_time, source_close_time,
            source_time_unit, open_price, high_price, low_price, close_price, volume, quote_asset_volume, created_at, updated_at
        ) select ?, ?, t, t + ? * interval '1 hour' - interval '1 millisecond',
            (extract(epoch from t) * 1000)::bigint, (extract(epoch from t) * 1000)::bigint + ? * 3600000::bigint - 1,
            'MILLISECONDS', 100 + h, 110 + h, 90 + h, 105 + h, 100, 10000, now(), now()
          from generate_series(0, ? - 1) h cross join lateral (select ?::timestamptz + h * ? * interval '1 hour' as t) candle""",
            symbolId, interval, hours, hours, count, Timestamp.from(day.atStartOfDay().toInstant(ZoneOffset.UTC)), hours)
    }

    private fun keys(symbolId: Long, table: String): List<Instant> {
        return jdbc.query("select window_start_time from $table where market_symbol_id=? order by window_start_time",
            { rs, _ -> rs.getTimestamp(1).toInstant() }, symbolId)
    }

    private fun unrelatedRows(symbolId: Long, lateDay: LocalDate): List<String> {
        return tables().flatMap { table -> jdbc.query("""select row(t.*)::text from $table t where market_symbol_id=?
            and (window_end_time <= ? or window_start_time >= ?) order by window_start_time""",
            { rs, _ -> rs.getString(1) }, symbolId,
            Timestamp.from(lateDay.atStartOfDay().toInstant(ZoneOffset.UTC)),
            Timestamp.from(lateDay.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC))) }
    }

    private fun allRows(symbolId: Long): List<String> {
        return tables().flatMap { table -> jdbc.query("select row(t.*)::text from $table t where market_symbol_id=? order by window_start_time",
            { rs, _ -> rs.getString(1) }, symbolId) }
    }

    private fun tables(): List<String> = listOf("chart_window_feature_fixed_12", "chart_window_feature_fixed_24",
        "chart_window_price_feature_v2_12", "chart_window_price_feature_v2_24")
}
