package wcwdfu.weasel.batch.search.dto;

import java.time.Instant;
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

    private static final List<Integer> DEFAULT_WINDOW_SIZES = List.of(12, 24, 48, 72, 96, 120, 144);
    private static final String DEFAULT_FEATURE_VERSION = "chart-window-v1";

    public static ChartWindowFeatureGenerationRequest from(Environment environment) {
        ChartWindowFeatureGenerationScope scope = ChartWindowFeatureGenerationScope.from(environment);

        ChartWindowFeatureGenerationRequest request = new ChartWindowFeatureGenerationRequest(
            scope.marketTypes(),
            scope.symbols(),
            scope.quoteAssets(),
            scope.intervals(),
            windowSizes(environment),
            scope.workerCount(),
            BinanceJobProperties.get(environment, "feature-version", DEFAULT_FEATURE_VERSION),
            scope.startTime(),
            scope.endTime()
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
        if (request.featureVersion().isBlank()) {
            throw new IllegalArgumentException("feature-version must not be blank.");
        }
    }
}
