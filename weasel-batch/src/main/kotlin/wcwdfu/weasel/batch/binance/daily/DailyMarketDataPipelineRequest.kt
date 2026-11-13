package wcwdfu.weasel.batch.binance.daily

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest
import wcwdfu.weasel.batch.binance.daily.preparation.DailySymbolSelectionMode
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset

@kotlin.jvm.JvmRecord
data class DailyMarketDataPipelineRequest(
    val sourceCheckRequest: DailyKlineSourceCheckRequest?,
    val ingestionAttemptsPerRun: Int,
    val ingestionLeaseDuration: Duration?,
    val pipelineLeaseDuration: Duration?,
    val featureIntervals: MutableList<String>?,
    val featureWindowSizes: MutableList<Int>?,
    val featureVersion: String?
) {
    fun featureRequest(symbols: MutableList<String>?): ChartWindowFeatureGenerationRequest {
        return featureRequest(sourceCheckRequest!!.marketTypes, symbols)
    }

    fun featureRequest(
        marketTypes: MutableList<MarketType>?,
        symbols: MutableList<String>?
    ): ChartWindowFeatureGenerationRequest {
        val request = ChartWindowFeatureGenerationRequest(
            marketTypes,
            symbols,
            sourceCheckRequest!!.quoteAssets,
            featureIntervals,
            featureWindowSizes,
            1,
            featureVersion,
            sourceCheckRequest.targetDay!!.atStartOfDay().toInstant(ZoneOffset.UTC),
            sourceCheckRequest.targetDay.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC),
            includeTrailingOverlap = true
        )
        ChartWindowFeatureGenerationRequest.validate(request)
        return request
    }

    fun withTargetDay(targetDay: LocalDate?): DailyMarketDataPipelineRequest {
        return DailyMarketDataPipelineRequest(
            sourceCheckRequest!!.withTargetDay(targetDay),
            ingestionAttemptsPerRun,
            ingestionLeaseDuration,
            pipelineLeaseDuration,
            featureIntervals,
            featureWindowSizes,
            featureVersion
        )
    }

    private fun validate() {
        val sourceIntervals = sourceCheckRequest!!.intervals
        require(
            !(sourceCheckRequest.symbolSelectionMode == DailySymbolSelectionMode.AUTOMATIC_ELIGIBLE
                    && (sourceIntervals!!.size != BinanceJobProperties.TARGET_INTERVALS.size
                    || java.util.Set.copyOf<String>(sourceIntervals) != java.util.Set.copyOf<String>(BinanceJobProperties.TARGET_INTERVALS)))
        ) {
            ("run-daily-pipeline requires all source intervals: "
                    + java.lang.String.join(",", BinanceJobProperties.TARGET_INTERVALS))
        }
        require(!(ingestionAttemptsPerRun < 1 || ingestionAttemptsPerRun > 10)) { "daily-ingestion-attempts-per-run must be between 1 and 10." }
        require(!(ingestionLeaseDuration!!.isZero() || ingestionLeaseDuration.isNegative())) { "ingestion-lease-minutes must be greater than zero." }
        require(!(pipelineLeaseDuration!!.isZero() || pipelineLeaseDuration.isNegative())) { "daily-pipeline-lease-minutes must be greater than zero." }
        featureRequest(mutableListOf<kotlin.String>("__VALIDATION__"))
    }

    companion object {
        @kotlin.jvm.JvmOverloads
        fun from(environment: Environment, clock: Clock? = Clock.systemUTC()): DailyMarketDataPipelineRequest {
            val request = DailyMarketDataPipelineRequest(
                DailyKlineSourceCheckRequest.from(environment, clock!!),
                BinanceJobProperties.getInt(environment, "daily-ingestion-attempts-per-run", 2),
                Duration.ofMinutes(BinanceJobProperties.getInt(environment, "ingestion-lease-minutes", 10).toLong()),
                Duration.ofMinutes(
                    BinanceJobProperties.getInt(environment, "daily-pipeline-lease-minutes", 10).toLong()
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
                        .map<kotlin.String> { obj: Int -> java.lang.String.valueOf(obj) }.toList()
                ).stream().map<Int> { s: kotlin.String? -> s!!.toInt() }.toList(),
                BinanceJobProperties.get(environment, "feature-version", "chart-window-v1")
            )
            request.validate()
            return request
        }

        fun manual(
            manualRequest: DailyMarketDataManualRequest,
            environment: Environment,
            clock: Clock
        ): DailyMarketDataPipelineRequest {
            val sourceIntervals = manualRequest.getSourceIntervals()
            val request = DailyMarketDataPipelineRequest(
                DailyKlineSourceCheckRequest.manual(
                    manualRequest.targetDay,
                    manualRequest.getMarketTypes().stream()
                        .map<MarketType> { name: kotlin.String? -> MarketType.valueOf(name!!) }.toList(),
                    manualRequest.getSymbols(),
                    manualRequest.getQuoteAssets(),
                    sourceIntervals,
                    if (manualRequest.symbolSelectionMode == DailyMarketDataManualSymbolSelectionMode.ALL)
                        DailySymbolSelectionMode.MANUAL_ALL
                    else
                        DailySymbolSelectionMode.MANUAL_EXPLICIT,
                    environment,
                    clock
                ),
                BinanceJobProperties.getInt(environment, "daily-ingestion-attempts-per-run", 2),
                Duration.ofMinutes(BinanceJobProperties.getInt(environment, "ingestion-lease-minutes", 10).toLong()),
                Duration.ofMinutes(
                    BinanceJobProperties.getInt(environment, "daily-pipeline-lease-minutes", 10).toLong()
                ),
                featureIntervals(sourceIntervals),
                BinanceJobProperties.getCsv(
                    environment,
                    "feature-window-sizes",
                    "feature-window-size",
                    false,
                    ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES.stream()
                        .map<kotlin.String> { obj: Int -> java.lang.String.valueOf(obj) }.toList()
                ).stream().map<Int> { s: kotlin.String? -> s!!.toInt() }.toList(),
                BinanceJobProperties.get(environment, "feature-version", "chart-window-v1")
            )
            request.validate()
            return request
        }

        private fun featureIntervals(sourceIntervals: MutableList<kotlin.String>): MutableList<kotlin.String> {
            return ChartWindowFeaturePolicy.SUPPORTED_INTERVALS.stream()
                .filter { interval: kotlin.String? ->
                    when (interval) {
                        "5m", "15m", "30m" -> sourceIntervals.contains("5m")
                        "1h", "4h" -> sourceIntervals.contains("1h")
                        "1d", "3d", "1w" -> sourceIntervals.contains("1d")
                        else -> false
                    }
                }
                .toList()
        }
    }
}
