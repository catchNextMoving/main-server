package wcwdfu.weasel.batch.binance.daily.preparation

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset

@kotlin.jvm.JvmRecord
data class DailyKlineSourceCheckRequest(
    val targetDay: LocalDate?,
    val marketTypes: MutableList<MarketType>?,
    val symbols: MutableList<String>?,
    val quoteAssets: MutableList<String>?,
    val intervals: MutableList<String>?,
    val sourceDelayWarningAttempts: Int,
    val sourceStaleAttempts: Int,
    val pipelineFailureLimit: Int,
    val sourceCheckRetryInterval: Duration?,
    val sourceCheckWorkerCount: Int,
    val symbolSelectionMode: DailySymbolSelectionMode?
) {
    constructor(
        targetDay: LocalDate?,
        marketTypes: MutableList<MarketType>?,
        symbols: MutableList<String>?,
        quoteAssets: MutableList<String>?,
        intervals: MutableList<String>?,
        sourceDelayWarningAttempts: Int,
        sourceStaleAttempts: Int,
        pipelineFailureLimit: Int,
        sourceCheckRetryInterval: Duration?,
        sourceCheckWorkerCount: Int
    ) : this(
        targetDay,
        marketTypes,
        symbols,
        quoteAssets,
        intervals,
        sourceDelayWarningAttempts,
        sourceStaleAttempts,
        pipelineFailureLimit,
        sourceCheckRetryInterval,
        sourceCheckWorkerCount,
        DailySymbolSelectionMode.AUTOMATIC_ELIGIBLE
    )

    fun scopeKey(): String {
        val marketScope = marketTypes!!.stream()
            .map<String> { obj: MarketType -> obj.name }
            .sorted()
            .reduce { left: String, right: String -> left + "," + right }
            .orElseThrow()
        val quoteScope =
            quoteAssets!!.stream().sorted().reduce { left: String, right: String -> left + "," + right }.orElseThrow()
        val symbolScope = (if (symbols!!.isEmpty())
            "ALL"
        else
            symbols.stream().sorted().reduce { left: kotlin.String?, right: kotlin.String? -> left + "," + right }
                .orElseThrow())!!
        val intervalScope = intervals!!.stream().sorted(Comparator.naturalOrder<String?>())
            .reduce { left: String, right: String -> left + "," + right }
            .orElseThrow()
        val selectionScope = if (symbolSelectionMode != DailySymbolSelectionMode.AUTOMATIC_ELIGIBLE)
            "|MANUAL"
        else
            ""
        return ("BINANCE|" + marketScope + "|" + symbolScope + "|" + quoteScope + "|" + intervalScope
                + selectionScope)
    }

    fun withTargetDay(targetDay: LocalDate?): DailyKlineSourceCheckRequest {
        return DailyKlineSourceCheckRequest(
            targetDay,
            marketTypes,
            symbols,
            quoteAssets,
            intervals,
            sourceDelayWarningAttempts,
            sourceStaleAttempts,
            pipelineFailureLimit,
            sourceCheckRetryInterval,
            sourceCheckWorkerCount,
            symbolSelectionMode
        )
    }

    companion object {
        @kotlin.jvm.JvmOverloads
        fun from(environment: Environment, clock: Clock = Clock.systemUTC()): DailyKlineSourceCheckRequest {
            val targetDayValue = BinanceJobProperties.get(environment, "target-day")
            val targetDay = if (targetDayValue == null || targetDayValue.isJavaBlank())
                LocalDate.now(clock.withZone(ZoneOffset.UTC)).minusDays(1)
            else
                LocalDate.parse(targetDayValue.trim { it <= ' ' })

            var marketTypes = BinanceJobProperties.getOptionalMarketTypes(environment)
            if (marketTypes.isEmpty()) {
                marketTypes = java.util.List.of<MarketType>(MarketType.SPOT, MarketType.USD_M_FUTURES)
            }
            marketTypes = marketTypes.stream().distinct().toList()
            val symbols = BinanceJobProperties.getOptionalSymbolFilter(environment).stream()
                .distinct()
                .toList()
            var quoteAssets = BinanceJobProperties.getOptionalCsv(
                environment,
                "quote-assets",
                "quote-asset",
                true
            )
            if (quoteAssets.isEmpty()) quoteAssets = mutableListOf<String>("USDT")
            quoteAssets = quoteAssets.stream().distinct().toList()
            var intervals = BinanceJobProperties.getOptionalIntervals(environment)
            if (intervals.isEmpty() || (intervals.size == 1
                        && BinanceJobProperties.TARGET_INTERVALS_TOKEN.equals(intervals.get(0), ignoreCase = true)
                        )
            ) { intervals = BinanceJobProperties.TARGET_INTERVALS }
            intervals = intervals.stream().distinct().toList()

            val request = DailyKlineSourceCheckRequest(
                targetDay,
                marketTypes,
                symbols,
                quoteAssets,
                intervals,
                BinanceJobProperties.getInt(environment, "source-delay-warning-attempts", 3),
                BinanceJobProperties.getInt(environment, "source-stale-attempts", 6),
                BinanceJobProperties.getInt(environment, "pipeline-failure-limit", 3),
                Duration.ofMinutes(
                    BinanceJobProperties.getInt(environment, "source-check-retry-minutes", 240).toLong()
                ),
                BinanceJobProperties.getInt(environment, "source-check-worker-count", 12),
                DailySymbolSelectionMode.AUTOMATIC_ELIGIBLE
            )
            validate(request, LocalDate.now(clock.withZone(ZoneOffset.UTC)))
            return request
        }

        fun manual(
            targetDay: LocalDate?,
            marketTypes: MutableList<MarketType>?,
            symbols: MutableList<String>?,
            quoteAssets: MutableList<String>?,
            intervals: MutableList<String>?,
            symbolSelectionMode: DailySymbolSelectionMode?,
            environment: Environment,
            clock: Clock
        ): DailyKlineSourceCheckRequest {
            val request = DailyKlineSourceCheckRequest(
                targetDay,
                marketTypes,
                symbols,
                quoteAssets,
                intervals,
                BinanceJobProperties.getInt(environment, "source-delay-warning-attempts", 3),
                BinanceJobProperties.getInt(environment, "source-stale-attempts", 6),
                BinanceJobProperties.getInt(environment, "pipeline-failure-limit", 3),
                Duration.ofMinutes(
                    BinanceJobProperties.getInt(environment, "source-check-retry-minutes", 240).toLong()
                ),
                BinanceJobProperties.getInt(environment, "source-check-worker-count", 12),
                symbolSelectionMode
            )
            validate(request, LocalDate.now(clock.withZone(ZoneOffset.UTC)))
            require(!(symbolSelectionMode == DailySymbolSelectionMode.MANUAL_EXPLICIT && request.symbols!!.isEmpty())) { "Manual daily source check requires at least one symbol." }
            require(!(symbolSelectionMode == DailySymbolSelectionMode.MANUAL_ALL && !request.symbols!!.isEmpty())) { "Manual all-symbol source check must not contain explicit symbols." }
            return request
        }

        private fun validate(request: DailyKlineSourceCheckRequest, currentUtcDay: LocalDate?) {
            require(!request.marketTypes!!.contains(MarketType.COIN_M_FUTURES)) { "COIN_M_FUTURES daily source check is not supported yet." }
            require(!(request.marketTypes.isEmpty() || request.quoteAssets!!.isEmpty() || request.intervals!!.isEmpty())) { "Daily source check scope must not be empty." }
            require(BinanceJobProperties.TARGET_INTERVALS.containsAll(request.intervals)) { "Daily source check supports only 5m, 1h, and 1d source intervals." }
            require(request.targetDay!!.isBefore(currentUtcDay)) { "target-day must be earlier than the current UTC day." }
            require(request.sourceDelayWarningAttempts >= 1) { "source-delay-warning-attempts must be greater than zero." }
            require(request.sourceStaleAttempts > request.sourceDelayWarningAttempts) { "source-stale-attempts must be greater than source-delay-warning-attempts." }
            require(!(request.pipelineFailureLimit < 1 || request.pipelineFailureLimit > 100)) { "pipeline-failure-limit must be between 1 and 100." }
            require(!(request.sourceCheckRetryInterval!!.isZero() || request.sourceCheckRetryInterval.isNegative())) { "source-check-retry-minutes must be greater than zero." }
            require(!(request.sourceCheckWorkerCount < 1 || request.sourceCheckWorkerCount > 32)) { "source-check-worker-count must be between 1 and 32." }
        }
    }
}
