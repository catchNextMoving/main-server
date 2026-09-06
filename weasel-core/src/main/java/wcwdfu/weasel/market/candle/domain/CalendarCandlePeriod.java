package wcwdfu.weasel.market.candle.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

public enum CalendarCandlePeriod {
    WEEK("week"), MONTH("month"), YEAR("year");

    private final String sqlUnit;

    CalendarCandlePeriod(String sqlUnit) {
        this.sqlUnit = sqlUnit;
    }

    public static CalendarCandlePeriod fromCode(String code) {
        return switch (code) {
            case "1w" -> WEEK;
            case "1M" -> MONTH;
            case "1y" -> YEAR;
            default -> null;
        };
    }

    public LocalDate start(LocalDate date) {
        return switch (this) {
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> date.withDayOfMonth(1);
            case YEAR -> date.withDayOfYear(1);
        };
    }

    public LocalDate endExclusive(LocalDate date) {
        LocalDate start = start(date);
        return switch (this) {
            case WEEK -> start.plusWeeks(1);
            case MONTH -> start.plusMonths(1);
            case YEAR -> start.plusYears(1);
        };
    }

    public String sqlUnit() {
        return sqlUnit;
    }
}
