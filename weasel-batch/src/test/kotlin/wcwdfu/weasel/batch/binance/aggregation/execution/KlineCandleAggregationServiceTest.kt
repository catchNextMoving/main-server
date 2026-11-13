package wcwdfu.weasel.batch.binance.aggregation.execution

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter
import wcwdfu.weasel.market.candle.domain.KlineInterval
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.*

class KlineCandleAggregationServiceTest {
    private val jdbcTemplate: NamedParameterJdbcTemplate =
        Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
    private val intervalRepository: KlineIntervalRepository = Mockito.mock<KlineIntervalRepository>(
        KlineIntervalRepository::class.java
    )
    private val service = KlineCandleAggregationService(
        jdbcTemplate,
        intervalRepository
    )

    @Test
    fun dailyWeeklyAggregationShouldReadTheWholeBucketAcrossDayBoundaries() {
        org.mockito.kotlin.whenever(intervalRepository.findById("1d"))
            .thenReturn(Optional.of<KlineInterval>(KlineInterval("1d", 1440, true)))
        org.mockito.kotlin.whenever(intervalRepository.findById("1w"))
            .thenReturn(Optional.of<KlineInterval>(KlineInterval("1w", 10080, true)))
        org.mockito.kotlin.whenever(
            jdbcTemplate.update(
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<MapSqlParameterSource>()
            )
        ).thenReturn(1)
        val request = KlineCandleAggregationRequest(
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>("BTCUSDT"),
            mutableListOf<String>("USDT"),
            "1d",
            mutableListOf<String>("1w"),
            BinancePeriodFilter(
                MarketDataPeriodType.DAILY,
                null,
                null,
                LocalDate.parse("2026-05-20"),
                LocalDate.parse("2026-05-20")
            )
        )

        service.aggregate(request)

        val sqlCaptor = org.mockito.kotlin.argumentCaptor<String>()
        val parametersCaptor = org.mockito.kotlin.argumentCaptor<MapSqlParameterSource>()
        Mockito.verify<NamedParameterJdbcTemplate>(jdbcTemplate)
            .update(sqlCaptor.capture(), parametersCaptor.capture())
        val parameters = parametersCaptor.lastValue

        Assertions.assertThat(asInstant(parameters, "rangeStartTime")).isEqualTo(Instant.parse("2026-05-20T00:00:00Z"))
        Assertions.assertThat(asInstant(parameters, "rangeEndTime")).isEqualTo(Instant.parse("2026-05-21T00:00:00Z"))
        Assertions.assertThat(asInstant(parameters, "sourceStartTime")).isEqualTo(Instant.parse("2026-05-18T00:00:00Z"))
        Assertions.assertThat(asInstant(parameters, "sourceEndTime")).isEqualTo(Instant.parse("2026-05-25T00:00:00Z"))
        Assertions.assertThat(sqlCaptor.lastValue)
            .contains("bucket_open_time < :rangeEndTime")
            .contains("bucket_end_time > :rangeStartTime")
    }

    private fun asInstant(parameters: MapSqlParameterSource, name: String): Instant? {
        return (parameters.getValue(name) as Timestamp).toInstant()
    }
}
