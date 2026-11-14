package wcwdfu.weasel.batch.binance.audit

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

@kotlin.jvm.JvmRecord
data class HistoricalDayAuditRequest(
    val targetDay: LocalDate?,
    val marketTypes: MutableList<MarketType>?,
    val quoteAssets: MutableList<String>?,
    val workerCount: Int
) {
    companion object {
        fun from(environment: Environment): HistoricalDayAuditRequest { return from(environment, Clock.systemUTC()) }

        fun from(environment: Environment, clock: Clock): HistoricalDayAuditRequest {
            val targetDayValue = BinanceJobProperties.get(environment, "target-day")
            require(!(targetDayValue == null || targetDayValue.isJavaBlank())) { "target-day is required for historical day audit." }

            var marketTypes = BinanceJobProperties.getOptionalMarketTypes(environment)
            if (marketTypes.isEmpty()) marketTypes = java.util.List.of<MarketType>(MarketType.SPOT, MarketType.USD_M_FUTURES)
            marketTypes = marketTypes.stream().distinct().toList()

            var quoteAssets = BinanceJobProperties.getOptionalCsv(
                environment,
                "quote-assets",
                "quote-asset",
                true
            )
            if (quoteAssets.isEmpty()) quoteAssets = mutableListOf<String>("USDT")
            quoteAssets = quoteAssets.stream()
                .map<String> { value: String -> value.uppercase() }
                .distinct()
                .toList()

            val request = HistoricalDayAuditRequest(
                LocalDate.parse(targetDayValue.trim { it <= ' ' }),
                marketTypes,
                quoteAssets,
                BinanceJobProperties.getInt(environment, "worker-count", 16)
            )
            validate(request, LocalDate.now(clock.withZone(ZoneOffset.UTC)))
            return request
        }

        private fun validate(request: HistoricalDayAuditRequest, currentUtcDay: LocalDate?) {
            require(!(request.marketTypes!!.isEmpty() || request.quoteAssets!!.isEmpty())) { "Historical day audit scope must not be empty." }
            require(!request.marketTypes.contains(MarketType.COIN_M_FUTURES)) { "COIN_M_FUTURES historical day audit is not supported yet." }
            require(request.targetDay!!.isBefore(currentUtcDay)) { "target-day must be earlier than the current UTC day." }
            require(!(request.workerCount < 1 || request.workerCount > 32)) { "worker-count must be between 1 and 32." }
        }
    }
}
