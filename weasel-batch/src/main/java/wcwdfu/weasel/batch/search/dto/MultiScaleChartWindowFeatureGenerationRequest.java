package wcwdfu.weasel.batch.search.dto;

import java.time.Instant;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record MultiScaleChartWindowFeatureGenerationRequest(
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    List<String> intervals,
    List<Integer> rawWindowSizes,
    int embeddingResolution,
    int workerCount,
    String featureVersion,
    Instant startTime,
    Instant endTime
) {

    private static final List<Integer> SUPPORTED_RAW_WINDOW_SIZES = List.of(48, 72, 96, 120, 144);
    private static final List<Integer> DEFAULT_RAW_WINDOW_SIZES = List.of(72, 96, 120, 144);
    private static final int DEFAULT_EMBEDDING_RESOLUTION = 96;
    private static final String DEFAULT_FEATURE_VERSION = "chart-multi-scale-v1";

    public static MultiScaleChartWindowFeatureGenerationRequest from(Environment environment) {
        ChartWindowFeatureGenerationScope scope = ChartWindowFeatureGenerationScope.from(environment);
        MultiScaleChartWindowFeatureGenerationRequest request = new MultiScaleChartWindowFeatureGenerationRequest(
            scope.marketTypes(),
            scope.symbols(),
            scope.quoteAssets(),
            scope.intervals(),
            rawWindowSizes(environment),
            BinanceJobProperties.getInt(environment, "embedding-resolution", DEFAULT_EMBEDDING_RESOLUTION),
            scope.workerCount(),
            BinanceJobProperties.get(environment, "feature-version", DEFAULT_FEATURE_VERSION),
            scope.startTime(),
            scope.endTime()
        );
        validate(request);
        return request;
    }

    private static List<Integer> rawWindowSizes(Environment environment) {
        return BinanceJobProperties.getCsv(
                environment,
                "raw-window-sizes",
                "raw-window-size",
                false,
                DEFAULT_RAW_WINDOW_SIZES.stream().map(String::valueOf).toList()
            ).stream()
            .map(Integer::parseInt)
            .toList();
    }

    private static void validate(MultiScaleChartWindowFeatureGenerationRequest request) {
        if (request.rawWindowSizes().isEmpty()) {
            throw new IllegalArgumentException("raw-window-sizes must not be empty.");
        }
        for (int rawWindowSize : request.rawWindowSizes()) {
            if (!SUPPORTED_RAW_WINDOW_SIZES.contains(rawWindowSize)) {
                throw new IllegalArgumentException("Unsupported raw-window-size: " + rawWindowSize);
            }
        }
        if (request.embeddingResolution() != DEFAULT_EMBEDDING_RESOLUTION) {
            throw new IllegalArgumentException("embedding-resolution must be 96.");
        }
        if (request.featureVersion().isBlank()) {
            throw new IllegalArgumentException("feature-version must not be blank.");
        }
    }
}
