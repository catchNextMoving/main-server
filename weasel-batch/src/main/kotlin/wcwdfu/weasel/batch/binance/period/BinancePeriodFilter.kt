package wcwdfu.weasel.batch.binance.period

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import java.time.LocalDate
import java.time.YearMonth
import java.time.chrono.ChronoLocalDate

@kotlin.jvm.JvmRecord
data class BinancePeriodFilter(
    val periodType: MarketDataPeriodType?,
    val startMonth: YearMonth?,
    val endMonth: YearMonth?,
    val startDay: LocalDate?,
    val endDay: LocalDate?
) {
    fun hasRange(): Boolean { return startMonth != null || startDay != null }

    fun hasDayRange(): Boolean { return startDay != null }

    fun periodStartInclusive(): LocalDate {
        if (startMonth != null) return startMonth.atDay(1)
        if (startDay != null) return startDay
        return LocalDate.of(1970, 1, 1)
    }

    fun periodEndExclusive(): LocalDate {
        if (endMonth != null) return endMonth.plusMonths(1).atDay(1)
        if (endDay != null) return endDay.plusDays(1)
        return LocalDate.of(9999, 12, 31)
    }

    companion object {
        fun from(environment: Environment, defaultPeriodType: MarketDataPeriodType?): BinancePeriodFilter {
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

            val periodType: MarketDataPeriodType? =
                resolvePeriodType(environment, defaultPeriodType, hasMonthRange, hasDayRange)
            require(!(hasMonthRange && periodType != MarketDataPeriodType.MONTHLY)) { "month filters require period-type=MONTHLY." }
            require(!(hasDayRange && periodType != MarketDataPeriodType.DAILY)) { "day filters require period-type=DAILY." }

            validateOrder<YearMonth?>(startMonth, endMonth, "start-month")
            validateOrder<ChronoLocalDate?>(startDay, endDay, "start-day")

            return BinancePeriodFilter(periodType, startMonth, endMonth, startDay, endDay)
        }

        private fun resolvePeriodType(
            environment: Environment,
            defaultPeriodType: MarketDataPeriodType?,
            hasMonthRange: Boolean,
            hasDayRange: Boolean
        ): MarketDataPeriodType? {
            val value = BinanceJobProperties.get(environment, "period-type")
            if (value != null && !value.isJavaBlank()) {
                return MarketDataPeriodType.valueOf(value.trim { it <= ' ' }.uppercase().replace('-', '_'))
            }
            if (hasMonthRange) return MarketDataPeriodType.MONTHLY
            if (hasDayRange) return MarketDataPeriodType.DAILY
            return defaultPeriodType
        }

        private fun getOptionalYearMonth(environment: Environment, key: String?): YearMonth? {
            val value = BinanceJobProperties.get(environment, key!!)
            if (value == null || value.isJavaBlank()) return null
            return YearMonth.parse(value.trim { it <= ' ' })
        }

        private fun getOptionalLocalDate(environment: Environment, key: String?): LocalDate? {
            val value = BinanceJobProperties.get(environment, key!!)
            if (value == null || value.isJavaBlank()) return null
            return LocalDate.parse(value.trim { it <= ' ' })
        }

        private fun validateTargetRangeCombination(
            target: Any?,
            start: Any?,
            end: Any?,
            targetKey: String?,
            startKey: String?,
            endKey: String?
        ) {
            require(!(target != null && (start != null || end != null))) { targetKey + " cannot be combined with " + startKey + "/" + endKey + "." }
        }

        private fun validateRangePair(start: Any?, end: Any?, startKey: String?, endKey: String?) {
            require((start == null) == (end == null)) { startKey + " and " + endKey + " must be provided together." }
        }

        private fun <T : Comparable<T?>?> validateOrder(start: T?, end: T?, startKey: String?) {
            require(!(start != null && start.compareTo(end) > 0)) { startKey + " must be earlier than or equal to its end value." }
        }
    }
}
