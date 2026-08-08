package wcwdfu.weasel.batch.search.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.YearMonth;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.symbol.domain.MarketType;

record ChartWindowFeatureGenerationScope(
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    List<String> intervals,
    int workerCount,
    Instant startTime,
    Instant endTime
) {

    private static final List<String> DEFAULT_INTERVALS = List.of("1h", "4h", "1d", "3d", "1w");

    static ChartWindowFeatureGenerationScope from(Environment environment) {
        InstantRange targetRange = targetRange(environment);
        ChartWindowFeatureGenerationScope scope = new ChartWindowFeatureGenerationScope(
            BinanceJobProperties.getOptionalMarketTypes(environment),
            BinanceJobProperties.getOptionalSymbolFilter(environment),
            BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
            BinanceJobProperties.getCsv(environment, "intervals", "interval", false, DEFAULT_INTERVALS),
            BinanceJobProperties.getInt(environment, "worker-count", defaultWorkerCount()),
            targetRange.startTime(),
            targetRange.endTime()
        );
        validate(scope);
        return scope;
    }

    private static InstantRange targetRange(Environment environment) {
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
        if (!hasMonthRange && !hasDayRange) {
            throw new IllegalArgumentException(
                "target-month, start-month/end-month, target-day, or start-day/end-day must be provided."
            );
        }

        if (hasMonthRange) {
            if (startMonth.isAfter(endMonth)) {
                throw new IllegalArgumentException("start-month must be earlier than or equal to end-month.");
            }
            return new InstantRange(
                startMonth.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                endMonth.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
            );
        }

        if (startDay.isAfter(endDay)) {
            throw new IllegalArgumentException("start-day must be earlier than or equal to end-day.");
        }
        return new InstantRange(
            startDay.atStartOfDay().toInstant(ZoneOffset.UTC),
            endDay.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        );
    }

    private static void validate(ChartWindowFeatureGenerationScope scope) {
        for (String interval : scope.intervals()) {
            if (!DEFAULT_INTERVALS.contains(interval)) {
                throw new IllegalArgumentException("Unsupported interval: " + interval);
            }
        }
        if (scope.workerCount() < 1) {
            throw new IllegalArgumentException("worker-count must be greater than or equal to 1.");
        }
    }

    private static int defaultWorkerCount() {
        int halfProcessors = Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
        return Math.min(4, halfProcessors);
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

    private record InstantRange(
        Instant startTime,
        Instant endTime
    ) {
    }
}
