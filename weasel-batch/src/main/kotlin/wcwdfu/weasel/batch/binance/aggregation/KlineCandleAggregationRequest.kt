package wcwdfu.weasel.batch.binance.aggregation

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.LocalDate
import java.time.YearMonth

@kotlin.jvm.JvmRecord
data class KlineCandleAggregationRequest(
    val marketTypes: MutableList<MarketType>?,
    val symbols: MutableList<String>?,
    val quoteAssets: MutableList<String>?,
    val sourceInterval: String?,
    val targetIntervals: MutableList<String>?,
    val periodFilter: BinancePeriodFilter?
) {
    fun periodType(): MarketDataPeriodType? { return periodFilter!!.periodType }

    fun rangeStartInclusive(): LocalDate? { return periodFilter!!.periodStartInclusive() }

    fun rangeEndExclusive(): LocalDate? { return periodFilter!!.periodEndExclusive() }

    fun startMonth(): YearMonth? { return periodFilter!!.startMonth }

    fun endMonth(): YearMonth? { return periodFilter!!.endMonth }

    fun startDay(): LocalDate? { return periodFilter!!.startDay }

    fun endDay(): LocalDate? { return periodFilter!!.endDay }

    companion object {
        fun from(environment: Environment): KlineCandleAggregationRequest {
            val request = KlineCandleAggregationRequest(
                BinanceJobProperties.getOptionalMarketTypes(environment),
                BinanceJobProperties.getOptionalSymbolFilter(environment),
                BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
                BinanceJobProperties.get(environment, "source-interval", "5m"),
                BinanceJobProperties.getCsv(
                    environment,
                    "target-intervals",
                    "target-interval",
                    false,
                    mutableListOf<String>("15m", "30m")
                ),
                BinancePeriodFilter.from(environment, null)
            )
            require(request.periodFilter!!.hasRange()) { "target-month, start-month/end-month, target-day, or start-day/end-day must be provided." }
            require(!request.targetIntervals!!.contains(request.sourceInterval)) { "target-intervals cannot contain source-interval." }
            return request
        }
    }
}
