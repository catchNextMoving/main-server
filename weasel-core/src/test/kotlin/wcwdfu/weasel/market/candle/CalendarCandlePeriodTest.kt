package wcwdfu.weasel.market.candle

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod
import java.time.LocalDate

class CalendarCandlePeriodTest {
    @Test
    fun monthUsesCalendarBoundariesIncludingLeapFebruary() {
        val period = CalendarCandlePeriod.fromCode("1M")
        Assertions.assertThat(period!!.start(LocalDate.parse("2024-02-29"))).isEqualTo(LocalDate.parse("2024-02-01"))
        Assertions.assertThat(period.endExclusive(LocalDate.parse("2024-02-29")))
            .isEqualTo(LocalDate.parse("2024-03-01"))
        Assertions.assertThat(period.endExclusive(LocalDate.parse("2025-02-28")))
            .isEqualTo(LocalDate.parse("2025-03-01"))
    }

    @Test
    fun yearAndWeekCanStartBeforeTheRequestedMonth() {
        val day = LocalDate.parse("2025-01-01")
        Assertions.assertThat(CalendarCandlePeriod.WEEK.start(day)).isEqualTo(LocalDate.parse("2024-12-30"))
        Assertions.assertThat(CalendarCandlePeriod.WEEK.endExclusive(day)).isEqualTo(LocalDate.parse("2025-01-06"))
        Assertions.assertThat(CalendarCandlePeriod.YEAR.start(day.plusMonths(7))).isEqualTo(day)
        Assertions.assertThat(CalendarCandlePeriod.YEAR.endExclusive(day)).isEqualTo(LocalDate.parse("2026-01-01"))
    }
}
