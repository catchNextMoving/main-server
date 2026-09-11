package wcwdfu.weasel.batch.binance.daily.preparation;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record DailyKlineSourceCheckRequest(
    LocalDate targetDay,
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    List<String> intervals,
    int sourceDelayWarningAttempts,
    int sourceStaleAttempts,
    int pipelineFailureLimit,
    Duration sourceCheckRetryInterval,
    int sourceCheckWorkerCount,
    DailySymbolSelectionMode symbolSelectionMode
) {

    public DailyKlineSourceCheckRequest(
        LocalDate targetDay,
        List<MarketType> marketTypes,
        List<String> symbols,
        List<String> quoteAssets,
        List<String> intervals,
        int sourceDelayWarningAttempts,
        int sourceStaleAttempts,
        int pipelineFailureLimit,
        Duration sourceCheckRetryInterval,
        int sourceCheckWorkerCount
    ) {
        this(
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
        );
    }

    public static DailyKlineSourceCheckRequest from(Environment environment) {
        return from(environment, Clock.systemUTC());
    }

    public static DailyKlineSourceCheckRequest from(Environment environment, Clock clock) {
        String targetDayValue = BinanceJobProperties.get(environment, "target-day");
        LocalDate targetDay = targetDayValue == null || targetDayValue.isBlank()
            ? LocalDate.now(clock.withZone(ZoneOffset.UTC)).minusDays(1)
            : LocalDate.parse(targetDayValue.trim());

        List<MarketType> marketTypes = BinanceJobProperties.getOptionalMarketTypes(environment);
        if (marketTypes.isEmpty()) {
            marketTypes = List.of(MarketType.SPOT, MarketType.USD_M_FUTURES);
        }
        marketTypes = marketTypes.stream().distinct().toList();
        List<String> symbols = BinanceJobProperties.getOptionalSymbolFilter(environment).stream()
            .distinct()
            .toList();
        List<String> quoteAssets = BinanceJobProperties.getOptionalCsv(
            environment,
            "quote-assets",
            "quote-asset",
            true
        );
        if (quoteAssets.isEmpty()) {
            quoteAssets = List.of("USDT");
        }
        quoteAssets = quoteAssets.stream().distinct().toList();
        List<String> intervals = BinanceJobProperties.getOptionalIntervals(environment);
        if (intervals.isEmpty() || (
            intervals.size() == 1
                && BinanceJobProperties.TARGET_INTERVALS_TOKEN.equalsIgnoreCase(intervals.get(0))
        )) {
            intervals = BinanceJobProperties.TARGET_INTERVALS;
        }
        intervals = intervals.stream().distinct().toList();

        DailyKlineSourceCheckRequest request = new DailyKlineSourceCheckRequest(
            targetDay,
            marketTypes,
            symbols,
            quoteAssets,
            intervals,
            BinanceJobProperties.getInt(environment, "source-delay-warning-attempts", 3),
            BinanceJobProperties.getInt(environment, "source-stale-attempts", 6),
            BinanceJobProperties.getInt(environment, "pipeline-failure-limit", 3),
            Duration.ofMinutes(BinanceJobProperties.getInt(environment, "source-check-retry-minutes", 240)),
            BinanceJobProperties.getInt(environment, "source-check-worker-count", 12),
            DailySymbolSelectionMode.AUTOMATIC_ELIGIBLE
        );
        validate(request, LocalDate.now(clock.withZone(ZoneOffset.UTC)));
        return request;
    }

    public static DailyKlineSourceCheckRequest manual(
        LocalDate targetDay,
        List<MarketType> marketTypes,
        List<String> symbols,
        List<String> quoteAssets,
        List<String> intervals,
        DailySymbolSelectionMode symbolSelectionMode,
        Environment environment,
        Clock clock
    ) {
        DailyKlineSourceCheckRequest request = new DailyKlineSourceCheckRequest(
            targetDay,
            marketTypes,
            symbols,
            quoteAssets,
            intervals,
            BinanceJobProperties.getInt(environment, "source-delay-warning-attempts", 3),
            BinanceJobProperties.getInt(environment, "source-stale-attempts", 6),
            BinanceJobProperties.getInt(environment, "pipeline-failure-limit", 3),
            Duration.ofMinutes(BinanceJobProperties.getInt(environment, "source-check-retry-minutes", 240)),
            BinanceJobProperties.getInt(environment, "source-check-worker-count", 12),
            symbolSelectionMode
        );
        validate(request, LocalDate.now(clock.withZone(ZoneOffset.UTC)));
        if (symbolSelectionMode == DailySymbolSelectionMode.MANUAL_EXPLICIT && request.symbols().isEmpty()) {
            throw new IllegalArgumentException("Manual daily source check requires at least one symbol.");
        }
        if (symbolSelectionMode == DailySymbolSelectionMode.MANUAL_ALL && !request.symbols().isEmpty()) {
            throw new IllegalArgumentException("Manual all-symbol source check must not contain explicit symbols.");
        }
        return request;
    }

    public String scopeKey() {
        String marketScope = marketTypes.stream()
            .map(Enum::name)
            .sorted()
            .reduce((left, right) -> left + "," + right)
            .orElseThrow();
        String quoteScope = quoteAssets.stream().sorted().reduce((left, right) -> left + "," + right).orElseThrow();
        String symbolScope = symbols.isEmpty()
            ? "ALL"
            : symbols.stream().sorted().reduce((left, right) -> left + "," + right).orElseThrow();
        String intervalScope = intervals.stream().sorted(Comparator.naturalOrder())
            .reduce((left, right) -> left + "," + right)
            .orElseThrow();
        String selectionScope = symbolSelectionMode != DailySymbolSelectionMode.AUTOMATIC_ELIGIBLE
            ? "|MANUAL"
            : "";
        return "BINANCE|" + marketScope + "|" + symbolScope + "|" + quoteScope + "|" + intervalScope
            + selectionScope;
    }

    public DailyKlineSourceCheckRequest withTargetDay(LocalDate targetDay) {
        return new DailyKlineSourceCheckRequest(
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
        );
    }

    private static void validate(DailyKlineSourceCheckRequest request, LocalDate currentUtcDay) {
        if (request.marketTypes().contains(MarketType.COIN_M_FUTURES)) {
            throw new IllegalArgumentException("COIN_M_FUTURES daily source check is not supported yet.");
        }
        if (request.marketTypes().isEmpty() || request.quoteAssets().isEmpty() || request.intervals().isEmpty()) {
            throw new IllegalArgumentException("Daily source check scope must not be empty.");
        }
        if (!BinanceJobProperties.TARGET_INTERVALS.containsAll(request.intervals())) {
            throw new IllegalArgumentException("Daily source check supports only 5m, 1h, and 1d source intervals.");
        }
        if (!request.targetDay().isBefore(currentUtcDay)) {
            throw new IllegalArgumentException("target-day must be earlier than the current UTC day.");
        }
        if (request.sourceDelayWarningAttempts() < 1) {
            throw new IllegalArgumentException("source-delay-warning-attempts must be greater than zero.");
        }
        if (request.sourceStaleAttempts() <= request.sourceDelayWarningAttempts()) {
            throw new IllegalArgumentException(
                "source-stale-attempts must be greater than source-delay-warning-attempts."
            );
        }
        if (request.pipelineFailureLimit() < 1 || request.pipelineFailureLimit() > 100) {
            throw new IllegalArgumentException("pipeline-failure-limit must be between 1 and 100.");
        }
        if (request.sourceCheckRetryInterval().isZero() || request.sourceCheckRetryInterval().isNegative()) {
            throw new IllegalArgumentException("source-check-retry-minutes must be greater than zero.");
        }
        if (request.sourceCheckWorkerCount() < 1 || request.sourceCheckWorkerCount() > 32) {
            throw new IllegalArgumentException("source-check-worker-count must be between 1 and 32.");
        }
    }
}
