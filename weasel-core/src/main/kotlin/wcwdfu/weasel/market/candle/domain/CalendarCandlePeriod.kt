package wcwdfu.weasel.market.candle.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

enum class CalendarCandlePeriod(sqlUnit: String) {
    WEEK("week"), MONTH("month"), YEAR("year");

    private val sqlUnit: String?

    init { this.sqlUnit = sqlUnit }

    fun start(date: LocalDate): LocalDate {
        return when (this) {
            CalendarCandlePeriod.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            CalendarCandlePeriod.MONTH -> date.withDayOfMonth(1)
            CalendarCandlePeriod.YEAR -> date.withDayOfYear(1)
        }
    }

    fun endExclusive(date: LocalDate): LocalDate {
        val start = start(date)
        return when (this) {
            CalendarCandlePeriod.WEEK -> start.plusWeeks(1)
            CalendarCandlePeriod.MONTH -> start.plusMonths(1)
            CalendarCandlePeriod.YEAR -> start.plusYears(1)
        }
    }

    fun sqlUnit(): String? { return sqlUnit }

    companion object {
        fun fromCode(code: String): CalendarCandlePeriod? {
            return when (code) {
                "1w" -> CalendarCandlePeriod.WEEK
                "1M" -> CalendarCandlePeriod.MONTH
                "1y" -> CalendarCandlePeriod.YEAR
                else -> null
            }
        }
    }
}
