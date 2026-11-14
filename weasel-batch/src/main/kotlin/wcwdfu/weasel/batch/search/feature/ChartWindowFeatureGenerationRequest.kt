package wcwdfu.weasel.batch.search.feature

import wcwdfu.weasel.common.text.isJavaBlank

import kotlin.math.min
import kotlin.math.max
import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

@kotlin.jvm.JvmRecord
data class ChartWindowFeatureGenerationRequest(
    val marketTypes: MutableList<MarketType>?,
    val symbols: MutableList<String>?,
    val quoteAssets: MutableList<String>?,
    val intervals: MutableList<String>?,
    val windowSizes: MutableList<Int>?,
    val workerCount: Int,
    val featureVersion: String?,
    val startTime: Instant?,
    val endTime: Instant?,
    val includeTrailingOverlap: Boolean = false
) {
    @kotlin.jvm.JvmRecord
    private data class InstantRange(
        val startTime: Instant?,
        val endTime: Instant?
    )

    companion object {
        private const val DEFAULT_FEATURE_VERSION = "chart-window-v1"

        fun from(environment: Environment): ChartWindowFeatureGenerationRequest {
            val targetRange: InstantRange = targetRange(environment)

            val request = ChartWindowFeatureGenerationRequest(
                BinanceJobProperties.getOptionalMarketTypes(environment),
                BinanceJobProperties.getOptionalSymbolFilter(environment),
                BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
                BinanceJobProperties.getCsv(
                    environment,
                    "intervals",
                    "interval",
                    false,
                    ChartWindowFeaturePolicy.SUPPORTED_INTERVALS
                ),
                windowSizes(environment),
                BinanceJobProperties.getInt(environment, "worker-count", defaultWorkerCount()),
                BinanceJobProperties.get(environment, "feature-version", DEFAULT_FEATURE_VERSION),
                targetRange.startTime,
                targetRange.endTime
            )
            validate(request)
            return request
        }

        private fun targetRange(environment: Environment): InstantRange {
            val targetMonth: YearMonth? = getOptionalYearMonth(environment, "target-month")
            var startMonth: YearMonth? = getOptionalYearMonth(environment, "start-month")
            var endMonth: YearMonth? = getOptionalYearMonth(environment, "end-month")
            val targetDay: LocalDate? = getOptionalLocalDate(environment, "target-day")
            var startDay: LocalDate? = getOptionalLocalDate(environment, "start-day")
            var endDay: LocalDate? = getOptionalLocalDate(environment, "end-day")

            validateTargetRangeCombination(
                targetMonth,
                startMonth,
                endMonth,
                "target-month",
                "start-month",
                "end-month"
            )
            validateTargetRangeCombination(targetDay, startDay, endDay, "target-day", "start-day", "end-day")

            if (targetMonth != null) {
                startMonth = targetMonth
                endMonth = targetMonth
            }
            if (targetDay != null) {
                startDay = targetDay
                endDay = targetDay
            }

            validateRangePair(startMonth, endMonth, "start-month", "end-month")
            validateRangePair(startDay, endDay, "start-day", "end-day")

            val hasMonthRange = startMonth != null
            val hasDayRange = startDay != null
            require(!(hasMonthRange && hasDayRange)) { "month and day filters cannot be combined." }
            require(!(!hasMonthRange && !hasDayRange)) { "target-month, start-month/end-month, target-day, or start-day/end-day must be provided." }

            if (hasMonthRange) {
                require(!startMonth.isAfter(endMonth)) { "start-month must be earlier than or equal to end-month." }
                return InstantRange(
                    startMonth.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                    endMonth!!.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
                )
            }

            require(!startDay!!.isAfter(endDay)) { "start-day must be earlier than or equal to end-day." }
            return InstantRange(
                startDay.atStartOfDay().toInstant(ZoneOffset.UTC),
                endDay!!.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)
            )
        }

        private fun windowSizes(environment: Environment): MutableList<Int> {
            return BinanceJobProperties.getCsv(
                environment,
                "window-sizes",
                "window-size",
                false,
                ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES.stream().map<String> { obj: Int -> java.lang.String.valueOf(obj) }
                    .toList()
            ).stream()
                .map<Int> { s: kotlin.String? -> s!!.toInt() }
                .toList()
        }

        fun validate(request: ChartWindowFeatureGenerationRequest) {
            for (windowSize in request.windowSizes!!) {
                require(ChartWindowFeaturePolicy.SUPPORTED_WINDOW_SIZES.contains(windowSize)) { "Unsupported window-size: " + windowSize }
            }
            for (interval in request.intervals!!) {
                require(ChartWindowFeaturePolicy.SUPPORTED_INTERVALS.contains(interval)) { "Unsupported interval: " + interval }
            }
            val hasSupportedCombination = request.intervals.stream()
                .anyMatch { interval: kotlin.String? ->
                    request.windowSizes.stream()
                        .anyMatch { windowSize: Int -> ChartWindowFeaturePolicy.supports(interval, windowSize) }
                }
            require(hasSupportedCombination) { "No supported interval/window-size combination." }
            require(!request.featureVersion!!.isJavaBlank()) { "feature-version must not be blank." }
            require(request.workerCount >= 1) { "worker-count must be greater than or equal to 1." }
        }

        private fun defaultWorkerCount(): Int {
            val halfProcessors: Int = max(1, Runtime.getRuntime().availableProcessors() / 2)
            return min(4, halfProcessors)
        }

        private fun getOptionalYearMonth(environment: Environment, key: kotlin.String?): YearMonth? {
            val value = BinanceJobProperties.get(environment, key!!)
            if (value == null || value.isJavaBlank()) return null
            return YearMonth.parse(value.trim { it <= ' ' })
        }

        private fun getOptionalLocalDate(environment: Environment, key: kotlin.String?): LocalDate? {
            val value = BinanceJobProperties.get(environment, key!!)
            if (value == null || value.isJavaBlank()) return null
            return LocalDate.parse(value.trim { it <= ' ' })
        }

        private fun validateTargetRangeCombination(
            target: Any?,
            start: Any?,
            end: Any?,
            targetKey: kotlin.String?,
            startKey: kotlin.String?,
            endKey: kotlin.String?
        ) {
            require(!(target != null && (start != null || end != null))) { targetKey + " cannot be combined with " + startKey + "/" + endKey + "." }
        }

        private fun validateRangePair(start: Any?, end: Any?, startKey: kotlin.String?, endKey: kotlin.String?) {
            require((start == null) == (end == null)) { startKey + " and " + endKey + " must be provided together." }
        }
    }
}
