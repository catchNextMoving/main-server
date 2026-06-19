package wcwdfu.weasel.search.infra;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = false)
public record SearchEngineSearchResponse(
    String status,
    String requestId,
    String searchProfile,
    String querySource,
    Query query,
    SearchOptions searchOptions,
    List<Warning> warnings,
    List<String> missingFields,
    List<Result> results
) {

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Query(
        String symbol,
        String interval,
        Instant rangeStart,
        Instant rangeEnd,
        Integer detectedCandleCount,
        String searchProfile,
        Integer windowSize,
        Integer queryRawWindowSize,
        Integer embeddingResolution,
        String distanceMetric,
        String featureVersion
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record SearchOptions(
        String searchProfile,
        String interval,
        Integer windowSize,
        Integer queryRawWindowSize,
        Integer embeddingResolution,
        List<Integer> candidateRawWindowSizes,
        String distanceMetric,
        Integer topK,
        Filters filters,
        RerankWeights rerankWeights
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Filters(
        BigDecimal minMaxQuoteVolume
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record RerankWeights(
        Double priceShape,
        Double candleShape,
        Double wick,
        Double volatility,
        Double volumePattern,
        Double relativeTurningPoint,
        Double timeScalePenalty
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Warning(
        String code,
        String message
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Result(
        Integer rank,
        String symbol,
        String interval,
        Instant startTime,
        Instant endTime,
        Window window,
        Double distance,
        Double score,
        Scores scores,
        Metadata metadata,
        String chartDataRef,
        String explanation
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Window(
        String searchProfile,
        Integer windowSize,
        Integer rawWindowSize,
        Integer embeddingResolution,
        Double timeScaleRatio
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Scores(
        Double total,
        Double priceShape,
        Double candleShape,
        Double wick,
        Double volatility,
        Double volumePattern,
        Double relativeTurningPoint,
        Double timeScalePenalty
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Metadata(
        String marketType,
        Double priceChangePct,
        Double volatility,
        BigDecimal avgQuoteVolume,
        BigDecimal maxQuoteVolume,
        BigDecimal totalQuoteVolume,
        Double volumeSpikeRatio,
        Double volumeTrendSlope,
        String featureVersion
    ) {
    }
}
