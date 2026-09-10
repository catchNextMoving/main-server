package wcwdfu.weasel.batch.binance.recovery;

import java.time.Clock;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record HistoricalMonthRecoveryRequest(
    YearMonth targetMonth,
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    Integer maxSymbols,
    int sourceCheckWorkerCount,
    int symbolWorkerCount,
    int ingestionAttemptsPerRun,
    int maxIngestionAttempts,
    Duration ingestionLeaseDuration,
    Duration pipelineLeaseDuration,
    List<String> featureIntervals,
    List<Integer> featureWindowSizes,
    String featureVersion
) {

    public static HistoricalMonthRecoveryRequest from(Environment environment) {
        return from(environment, Clock.systemUTC());
    }

    static HistoricalMonthRecoveryRequest from(Environment environment, Clock clock) {
        return from(environment, clock, null);
    }

    public static HistoricalMonthRecoveryRequest manual(
        DailyMarketDataManualRequest request, Environment environment, Clock clock
    ) {
        if (request.getPeriodType() != DailyMarketDataManualRequestPeriodType.MONTHLY) {
            throw new IllegalArgumentException("Only MONTHLY requests can run historical month recovery.");
        }
        return from(environment, clock, request);
    }

    private static HistoricalMonthRecoveryRequest from(
        Environment environment, Clock clock, DailyMarketDataManualRequest manual
    ) {
        List<MarketType> marketTypes = manual == null ? BinanceJobProperties.getOptionalMarketTypes(environment)
            : manual.getMarketTypes().stream().map(MarketType::valueOf).toList();
        if (marketTypes.isEmpty()) marketTypes = List.of(MarketType.SPOT, MarketType.USD_M_FUTURES);
        List<String> quoteAssets = manual == null ? BinanceJobProperties.getOptionalCsv(
            environment,
            "quote-assets",
            "quote-asset",
            true
        ) : manual.getQuoteAssets();
        if (quoteAssets.isEmpty()) quoteAssets = List.of("USDT");

        HistoricalMonthRecoveryRequest request = new HistoricalMonthRecoveryRequest(
            manual == null ? YearMonth.parse(BinanceJobProperties.getRequired(environment, "target-month"))
                : YearMonth.from(manual.getTargetMonth()),
            marketTypes.stream().distinct().toList(),
            manual == null ? BinanceJobProperties.getOptionalSymbolFilter(environment).stream().distinct().toList()
                : manual.getSymbols(),
            quoteAssets.stream().distinct().toList(),
            manual == null ? BinanceJobProperties.getInteger(environment, "max-symbols") : null,
            BinanceJobProperties.getInt(environment, "source-check-worker-count", 16),
            BinanceJobProperties.getInt(environment, "worker-count", 2),
            BinanceJobProperties.getInt(environment, "daily-ingestion-attempts-per-run", 2),
            BinanceJobProperties.getInt(environment, "max-ingestion-attempts", 3),
            Duration.ofMinutes(BinanceJobProperties.getInt(environment, "ingestion-lease-minutes", 120)),
            Duration.ofMinutes(BinanceJobProperties.getInt(environment, "daily-pipeline-lease-minutes", 240)),
            BinanceJobProperties.getCsv(
                environment,
                "feature-intervals",
                "feature-interval",
                false,
                ChartWindowFeaturePolicy.SUPPORTED_INTERVALS
            ),
            BinanceJobProperties.getCsv(
                environment,
                "feature-window-sizes",
                "feature-window-size",
                false,
                ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES.stream().map(String::valueOf).toList()
            ).stream().map(Integer::parseInt).toList(),
            BinanceJobProperties.get(environment, "feature-version", "chart-window-v1")
        );
        validate(request, YearMonth.now(clock.withZone(ZoneOffset.UTC)));
        return request;
    }

    private static void validate(HistoricalMonthRecoveryRequest request, YearMonth currentUtcMonth) {
        if (!request.targetMonth().isBefore(currentUtcMonth)) {
            throw new IllegalArgumentException("target-month must be earlier than the current UTC month.");
        }
        if (request.marketTypes().isEmpty() || request.quoteAssets().isEmpty()) {
            throw new IllegalArgumentException("Historical month recovery scope must not be empty.");
        }
        if (request.marketTypes().contains(MarketType.COIN_M_FUTURES)) {
            throw new IllegalArgumentException("COIN_M_FUTURES historical month recovery is not supported yet.");
        }
        if (request.maxSymbols() != null && request.maxSymbols() < 1) {
            throw new IllegalArgumentException("max-symbols must be greater than zero.");
        }
        if (request.sourceCheckWorkerCount() < 1 || request.sourceCheckWorkerCount() > 32) {
            throw new IllegalArgumentException("source-check-worker-count must be between 1 and 32.");
        }
        if (request.symbolWorkerCount() < 1 || request.symbolWorkerCount() > 8) {
            throw new IllegalArgumentException("worker-count must be between 1 and 8 for historical recovery.");
        }
        if (request.maxIngestionAttempts() < 1 || request.maxIngestionAttempts() > 10) {
            throw new IllegalArgumentException("max-ingestion-attempts must be between 1 and 10.");
        }
        if (request.ingestionAttemptsPerRun() < 1 || request.ingestionAttemptsPerRun() > 10) {
            throw new IllegalArgumentException("daily-ingestion-attempts-per-run must be between 1 and 10.");
        }
        if (request.ingestionLeaseDuration().isZero() || request.ingestionLeaseDuration().isNegative()) {
            throw new IllegalArgumentException("ingestion-lease-minutes must be greater than zero.");
        }
        if (request.pipelineLeaseDuration().isZero() || request.pipelineLeaseDuration().isNegative()) {
            throw new IllegalArgumentException("daily-pipeline-lease-minutes must be greater than zero.");
        }
        for (String interval : request.featureIntervals()) {
            if (!ChartWindowFeaturePolicy.SUPPORTED_INTERVALS.contains(interval)) {
                throw new IllegalArgumentException("Unsupported feature interval: " + interval);
            }
        }
        for (int windowSize : request.featureWindowSizes()) {
            if (!ChartWindowFeaturePolicy.SUPPORTED_WINDOW_SIZES.contains(windowSize)) {
                throw new IllegalArgumentException("Unsupported feature window size: " + windowSize);
            }
        }
        if (request.featureVersion() == null || request.featureVersion().isBlank()) {
            throw new IllegalArgumentException("feature-version must not be blank.");
        }
    }
}
