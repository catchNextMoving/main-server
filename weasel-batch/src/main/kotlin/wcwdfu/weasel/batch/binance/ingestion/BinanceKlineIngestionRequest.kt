package wcwdfu.weasel.batch.binance.ingestion

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@kotlin.jvm.JvmRecord
data class BinanceKlineIngestionRequest(
    val marketType: MarketType?,
    val symbol: String?,
    val interval: String?,
    val periodType: MarketDataPeriodType?,
    val periodStart: LocalDate
) {
    fun periodStartTime(): Instant? { return normalizedPeriodStart().atStartOfDay().toInstant(ZoneOffset.UTC) }

    fun periodEndTime(): Instant? {
        val start = normalizedPeriodStart()
        val end = if (periodType == MarketDataPeriodType.DAILY) start.plusDays(1) else start.plusMonths(1)
        return end.atStartOfDay().toInstant(ZoneOffset.UTC)
    }

    private fun normalizedPeriodStart(): LocalDate {
        return if (periodType == MarketDataPeriodType.DAILY) periodStart else periodStart.withDayOfMonth(1)
    }

    companion object {
        fun from(environment: Environment): BinanceKlineIngestionRequest {
            return BinanceKlineIngestionRequest(
                BinanceJobProperties.getEnum<MarketType>(environment, "market-type", MarketType::class.java),
                BinanceJobProperties.getRequired(environment, "symbol").uppercase(),
                BinanceJobProperties.getRequired(environment, "interval"),
                BinanceJobProperties.getEnum<MarketDataPeriodType>(
                    environment,
                    "period-type",
                    MarketDataPeriodType::class.java
                ),
                LocalDate.parse(BinanceJobProperties.getRequired(environment, "period-start"))
            )
        }

        fun from(dataFile: MarketDataFile): BinanceKlineIngestionRequest {
            return BinanceKlineIngestionRequest(
                dataFile.marketSymbol!!.getMarketType(),
                dataFile.marketSymbol!!.symbol!!,
                dataFile.interval,
                dataFile.periodType,
                dataFile.periodStart!!
            )
        }
    }
}
