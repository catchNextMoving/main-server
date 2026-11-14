package wcwdfu.weasel.batch.binance.importing.discovery

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.LocalDate
import java.time.YearMonth

@kotlin.jvm.JvmRecord
data class BinanceMonthlyDiscoveryRequest(
    val marketTypes: MutableList<MarketType>?,
    val symbols: MutableList<String>?,
    val quoteAssets: MutableList<String>?,
    val intervals: MutableList<String>?,
    val maxSymbols: Int?,
    val periodFilter: BinancePeriodFilter?
) {
    fun periodType(): MarketDataPeriodType? { return periodFilter!!.periodType }

    fun startMonth(): YearMonth? { return periodFilter!!.startMonth }

    fun endMonth(): YearMonth? { return periodFilter!!.endMonth }

    fun startDay(): LocalDate? { return periodFilter!!.startDay }

    fun endDay(): LocalDate? { return periodFilter!!.endDay }

    companion object {
        fun from(environment: Environment): BinanceMonthlyDiscoveryRequest {
            val request = BinanceMonthlyDiscoveryRequest(
                BinanceJobProperties.getEnumCsv<MarketType>(
                    environment,
                    "market-types",
                    "market-type",
                    MarketType::class.java
                ),
                BinanceJobProperties.getCsv(environment, "symbols", "symbol", true),
                BinanceJobProperties.getCsv(
                    environment,
                    "quote-assets",
                    "quote-asset",
                    true,
                    mutableListOf<String>("USDT")
                ),
                BinanceJobProperties.getCsv(environment, "intervals", "interval"),
                BinanceJobProperties.getInteger(environment, "max-symbols"),
                BinancePeriodFilter.from(environment, MarketDataPeriodType.MONTHLY)
            )
            require(!(request.symbols!!.contains("ALL") && request.symbols.size > 1)) { "symbols=ALL cannot be combined with explicit symbols." }
            BinanceJobProperties.validateExclusiveToken(
                request.intervals!!,
                BinanceJobProperties.TARGET_INTERVALS_TOKEN,
                "intervals=TARGET cannot be combined with explicit intervals."
            )
            require(!(request.maxSymbols != null && request.maxSymbols < 1)) { "max-symbols must be greater than zero." }
            require(!(request.periodType() == MarketDataPeriodType.DAILY && !request.periodFilter!!.hasDayRange())) { "daily discovery requires target-day or start-day/end-day." }
            return request
        }
    }
}
