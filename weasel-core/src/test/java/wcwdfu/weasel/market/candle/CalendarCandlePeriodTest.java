package wcwdfu.weasel.market.candle;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod;

class CalendarCandlePeriodTest {

    @Test
    void monthUsesCalendarBoundariesIncludingLeapFebruary() {
        var period = CalendarCandlePeriod.fromCode("1M");
        assertThat(period.start(LocalDate.parse("2024-02-29"))).isEqualTo(LocalDate.parse("2024-02-01"));
        assertThat(period.endExclusive(LocalDate.parse("2024-02-29"))).isEqualTo(LocalDate.parse("2024-03-01"));
        assertThat(period.endExclusive(LocalDate.parse("2025-02-28"))).isEqualTo(LocalDate.parse("2025-03-01"));
    }

    @Test
    void yearAndWeekCanStartBeforeTheRequestedMonth() {
        var day = LocalDate.parse("2025-01-01");
        assertThat(CalendarCandlePeriod.WEEK.start(day)).isEqualTo(LocalDate.parse("2024-12-30"));
        assertThat(CalendarCandlePeriod.WEEK.endExclusive(day)).isEqualTo(LocalDate.parse("2025-01-06"));
        assertThat(CalendarCandlePeriod.YEAR.start(day.plusMonths(7))).isEqualTo(day);
        assertThat(CalendarCandlePeriod.YEAR.endExclusive(day)).isEqualTo(LocalDate.parse("2026-01-01"));
    }
}
