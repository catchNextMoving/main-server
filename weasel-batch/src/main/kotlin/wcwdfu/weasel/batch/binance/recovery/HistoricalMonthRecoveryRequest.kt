package wcwdfu.weasel.batch.binance.recovery

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Clock
import java.time.Duration
import java.time.YearMonth
import java.time.ZoneOffset

@kotlin.jvm.JvmRecord
data class HistoricalMonthRecoveryRequest(
    val targetMonth: YearMonth?,
    val marketTypes: MutableList<MarketType>?,
    val symbols: MutableList<String>?,
    val quoteAssets: MutableList<String>?,
    val maxSymbols: Int?,
    val sourceCheckWorkerCount: Int,
    val symbolWorkerCount: Int,
    val ingestionAttemptsPerRun: Int,
    val maxIngestionAttempts: Int,
    val ingestionLeaseDuration: Duration?,
    val pipelineLeaseDuration: Duration?,
    val featureIntervals: MutableList<String>?,
    val featureWindowSizes: MutableList<Int>?,
    val featureVersion: String?
) {
    companion object {
        fun from(environment: Environment): HistoricalMonthRecoveryRequest {
            return from(environment, Clock.systemUTC())
        }

        fun from(environment: Environment, clock: Clock): HistoricalMonthRecoveryRequest {
            return from(environment, clock, null)
        }

        fun manual(
            request: DailyMarketDataManualRequest, environment: Environment, clock: Clock
        ): HistoricalMonthRecoveryRequest {
            require(request.periodType == DailyMarketDataManualRequestPeriodType.MONTHLY) { "Only MONTHLY requests can run historical month recovery." }
            return from(environment, clock, request)
        }

        private fun from(
            environment: Environment, clock: Clock, manual: DailyMarketDataManualRequest?
        ): HistoricalMonthRecoveryRequest {
            var marketTypes = if (manual == null)
                BinanceJobProperties.getOptionalMarketTypes(environment)
            else
                manual.getMarketTypes().stream().map<MarketType> { name: String -> MarketType.valueOf(name) }
                    .toList()
            if (marketTypes.isEmpty()) marketTypes = java.util.List.of<MarketType>(MarketType.SPOT, MarketType.USD_M_FUTURES)
            var quoteAssets = if (manual == null) BinanceJobProperties.getOptionalCsv(
                environment,
                "quote-assets",
                "quote-asset",
                true
            ) else manual.getQuoteAssets()
            if (quoteAssets.isEmpty()) quoteAssets = mutableListOf<String>("USDT")

            val request = HistoricalMonthRecoveryRequest(
                if (manual == null)
                    YearMonth.parse(BinanceJobProperties.getRequired(environment, "target-month"))
                else
                    YearMonth.from(manual.targetMonth),
                marketTypes.stream().distinct().toList(),
                if (manual == null)
                    BinanceJobProperties.getOptionalSymbolFilter(environment).stream().distinct().toList()
                else
                    manual.getSymbols(),
                quoteAssets.stream().distinct().toList(),
                if (manual == null) BinanceJobProperties.getInteger(environment, "max-symbols") else null,
                BinanceJobProperties.getInt(environment, "source-check-worker-count", 16),
                BinanceJobProperties.getInt(environment, "worker-count", 2),
                BinanceJobProperties.getInt(environment, "daily-ingestion-attempts-per-run", 2),
                BinanceJobProperties.getInt(environment, "max-ingestion-attempts", 3),
                Duration.ofMinutes(BinanceJobProperties.getInt(environment, "ingestion-lease-minutes", 120).toLong()),
                Duration.ofMinutes(
                    BinanceJobProperties.getInt(environment, "daily-pipeline-lease-minutes", 240).toLong()
                ),
                BinanceJobProperties.getCsv(
                    environment,
                    "feature-intervals",
                    "feature-interval",
                    false,
                    ChartWindowFeaturePolicy.SUPPORTED_INTERVALS
                ),
                BinanceJobProperties.getCsv(
                    environment,
                    "feature-window-sizes",
                    "feature-window-size",
                    false,
                    ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES.stream()
                        .map<String> { obj: Int -> java.lang.String.valueOf(obj) }.toList()
                ).stream().map<Int> { s: kotlin.String? -> s!!.toInt() }.toList(),
                BinanceJobProperties.get(environment, "feature-version", "chart-window-v1")
            )
            validate(request, YearMonth.now(clock.withZone(ZoneOffset.UTC)))
            return request
        }

        private fun validate(request: HistoricalMonthRecoveryRequest, currentUtcMonth: YearMonth?) {
            require(request.targetMonth!!.isBefore(currentUtcMonth)) { "target-month must be earlier than the current UTC month." }
            require(!(request.marketTypes!!.isEmpty() || request.quoteAssets!!.isEmpty())) { "Historical month recovery scope must not be empty." }
            require(!request.marketTypes.contains(MarketType.COIN_M_FUTURES)) { "COIN_M_FUTURES historical month recovery is not supported yet." }
            require(!(request.maxSymbols != null && request.maxSymbols < 1)) { "max-symbols must be greater than zero." }
            require(!(request.sourceCheckWorkerCount < 1 || request.sourceCheckWorkerCount > 32)) { "source-check-worker-count must be between 1 and 32." }
            require(!(request.symbolWorkerCount < 1 || request.symbolWorkerCount > 8)) { "worker-count must be between 1 and 8 for historical recovery." }
            require(!(request.maxIngestionAttempts < 1 || request.maxIngestionAttempts > 10)) { "max-ingestion-attempts must be between 1 and 10." }
            require(!(request.ingestionAttemptsPerRun < 1 || request.ingestionAttemptsPerRun > 10)) { "daily-ingestion-attempts-per-run must be between 1 and 10." }
            require(!(request.ingestionLeaseDuration!!.isZero() || request.ingestionLeaseDuration.isNegative())) { "ingestion-lease-minutes must be greater than zero." }
            require(!(request.pipelineLeaseDuration!!.isZero() || request.pipelineLeaseDuration.isNegative())) { "daily-pipeline-lease-minutes must be greater than zero." }
            for (interval in request.featureIntervals!!) {
                require(ChartWindowFeaturePolicy.SUPPORTED_INTERVALS.contains(interval)) { "Unsupported feature interval: " + interval }
            }
            for (windowSize in request.featureWindowSizes!!) {
                require(ChartWindowFeaturePolicy.SUPPORTED_WINDOW_SIZES.contains(windowSize)) { "Unsupported feature window size: " + windowSize }
            }
            require(!(request.featureVersion == null || request.featureVersion.isJavaBlank())) { "feature-version must not be blank." }
        }
    }
}
