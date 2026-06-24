package wcwdfu.weasel.batch.search.dto;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.YearMonth;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record ChartWindowFeatureGenerationRequest(
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    List<String> intervals,
    List<Integer> windowSizes,
    int workerCount,
    String featureVersion,
    Instant startTime,
    Instant endTime
) {

    private static final List<String> DEFAULT_INTERVALS = List.of("1h", "4h", "1d", "3d", "1w");
    private static final List<Integer> DEFAULT_WINDOW_SIZES = List.of(12, 24, 48, 96);
    private static final String DEFAULT_FEATURE_VERSION = "chart-window-v1";

    public static ChartWindowFeatureGenerationRequest from(Environment environment) {
        YearMonth startMonth = YearMonth.parse(BinanceJobProperties.getRequired(environment, "start-month"));
        YearMonth endMonth = YearMonth.parse(BinanceJobProperties.getRequired(environment, "end-month"));
        if (startMonth.isAfter(endMonth)) {
            throw new IllegalArgumentException("start-month must be earlier than or equal to end-month.");
        }

        ChartWindowFeatureGenerationRequest request = new ChartWindowFeatureGenerationRequest(
            BinanceJobProperties.getOptionalMarketTypes(environment),
            BinanceJobProperties.getOptionalSymbolFilter(environment),
            BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
            BinanceJobProperties.getCsv(environment, "intervals", "interval", false, DEFAULT_INTERVALS),
            windowSizes(environment),
            BinanceJobProperties.getInt(environment, "worker-count", defaultWorkerCount()),
            BinanceJobProperties.get(environment, "feature-version", DEFAULT_FEATURE_VERSION),
            startMonth.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
            endMonth.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        );
        validate(request);
        return request;
    }

    private static List<Integer> windowSizes(Environment environment) {
        return BinanceJobProperties.getCsv(
                environment,
                "window-sizes",
                "window-size",
                false,
                DEFAULT_WINDOW_SIZES.stream().map(String::valueOf).toList()
            ).stream()
            .map(Integer::parseInt)
            .toList();
    }

    private static void validate(ChartWindowFeatureGenerationRequest request) {
        for (int windowSize : request.windowSizes()) {
            if (!DEFAULT_WINDOW_SIZES.contains(windowSize)) {
                throw new IllegalArgumentException("Unsupported window-size: " + windowSize);
            }
        }
        for (String interval : request.intervals()) {
            if (!DEFAULT_INTERVALS.contains(interval)) {
                throw new IllegalArgumentException("Unsupported interval: " + interval);
            }
        }
        if (request.featureVersion().isBlank()) {
            throw new IllegalArgumentException("feature-version must not be blank.");
        }
        if (request.workerCount() < 1) {
            throw new IllegalArgumentException("worker-count must be greater than or equal to 1.");
        }
    }

    private static int defaultWorkerCount() {
        int halfProcessors = Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
        return Math.min(4, halfProcessors);
    }
}
