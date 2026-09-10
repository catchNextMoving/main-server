package wcwdfu.weasel.batch.binance.period;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Locale;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;

public record BinancePeriodFilter(
    MarketDataPeriodType periodType,
    YearMonth startMonth,
    YearMonth endMonth,
    LocalDate startDay,
    LocalDate endDay
) {

    public static BinancePeriodFilter from(Environment environment, MarketDataPeriodType defaultPeriodType) {
        YearMonth targetMonth = getOptionalYearMonth(environment, "target-month");
        YearMonth startMonth = getOptionalYearMonth(environment, "start-month");
        YearMonth endMonth = getOptionalYearMonth(environment, "end-month");
        LocalDate targetDay = getOptionalLocalDate(environment, "target-day");
        LocalDate startDay = getOptionalLocalDate(environment, "start-day");
        LocalDate endDay = getOptionalLocalDate(environment, "end-day");

        validateTargetRangeCombination(targetMonth, startMonth, endMonth, "target-month", "start-month", "end-month");
        validateTargetRangeCombination(targetDay, startDay, endDay, "target-day", "start-day", "end-day");

        if (targetMonth != null) {
            startMonth = targetMonth;
            endMonth = targetMonth;
        }
        if (targetDay != null) {
            startDay = targetDay;
            endDay = targetDay;
        }

        validateRangePair(startMonth, endMonth, "start-month", "end-month");
        validateRangePair(startDay, endDay, "start-day", "end-day");

        boolean hasMonthRange = startMonth != null;
        boolean hasDayRange = startDay != null;
        if (hasMonthRange && hasDayRange) {
            throw new IllegalArgumentException("month and day filters cannot be combined.");
        }

        MarketDataPeriodType periodType = resolvePeriodType(environment, defaultPeriodType, hasMonthRange, hasDayRange);
        if (hasMonthRange && periodType != MarketDataPeriodType.MONTHLY) {
            throw new IllegalArgumentException("month filters require period-type=MONTHLY.");
        }
        if (hasDayRange && periodType != MarketDataPeriodType.DAILY) {
            throw new IllegalArgumentException("day filters require period-type=DAILY.");
        }

        validateOrder(startMonth, endMonth, "start-month");
        validateOrder(startDay, endDay, "start-day");

        return new BinancePeriodFilter(periodType, startMonth, endMonth, startDay, endDay);
    }

    public boolean hasRange() {
        return startMonth != null || startDay != null;
    }

    public boolean hasDayRange() {
        return startDay != null;
    }

    public LocalDate periodStartInclusive() {
        if (startMonth != null) {
            return startMonth.atDay(1);
        }
        if (startDay != null) {
            return startDay;
        }
        return LocalDate.of(1970, 1, 1);
    }

    public LocalDate periodEndExclusive() {
        if (endMonth != null) {
            return endMonth.plusMonths(1).atDay(1);
        }
        if (endDay != null) {
            return endDay.plusDays(1);
        }
        return LocalDate.of(9999, 12, 31);
    }

    private static MarketDataPeriodType resolvePeriodType(
        Environment environment,
        MarketDataPeriodType defaultPeriodType,
        boolean hasMonthRange,
        boolean hasDayRange
    ) {
        String value = BinanceJobProperties.get(environment, "period-type");
        if (value != null && !value.isBlank()) {
            return MarketDataPeriodType.valueOf(value.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        }
        if (hasMonthRange) {
            return MarketDataPeriodType.MONTHLY;
        }
        if (hasDayRange) {
            return MarketDataPeriodType.DAILY;
        }
        return defaultPeriodType;
    }

    private static YearMonth getOptionalYearMonth(Environment environment, String key) {
        String value = BinanceJobProperties.get(environment, key);
        if (value == null || value.isBlank()) {
            return null;
        }
        return YearMonth.parse(value.trim());
    }

    private static LocalDate getOptionalLocalDate(Environment environment, String key) {
        String value = BinanceJobProperties.get(environment, key);
        if (value == null || value.isBlank()) {
            return null;
        }
        return LocalDate.parse(value.trim());
    }

    private static void validateTargetRangeCombination(
        Object target,
        Object start,
        Object end,
        String targetKey,
        String startKey,
        String endKey
    ) {
        if (target != null && (start != null || end != null)) {
            throw new IllegalArgumentException(targetKey + " cannot be combined with " + startKey + "/" + endKey + ".");
        }
    }

    private static void validateRangePair(Object start, Object end, String startKey, String endKey) {
        if ((start == null) != (end == null)) {
            throw new IllegalArgumentException(startKey + " and " + endKey + " must be provided together.");
        }
    }

    private static <T extends Comparable<T>> void validateOrder(T start, T end, String startKey) {
        if (start != null && start.compareTo(end) > 0) {
            throw new IllegalArgumentException(startKey + " must be earlier than or equal to its end value.");
        }
    }
}
