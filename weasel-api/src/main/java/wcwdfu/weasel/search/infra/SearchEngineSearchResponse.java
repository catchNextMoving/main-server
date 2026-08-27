package wcwdfu.weasel.search.infra;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;

@JsonIgnoreProperties(ignoreUnknown = false)
public record SearchEngineSearchResponse(
    String status,
    @JsonProperty("request_id")
    String requestId,
    @JsonProperty("search_profile")
    String searchProfile,
    @JsonProperty("query_source")
    String querySource,
    @JsonProperty("input_pattern")
    ChartSearchInputPattern inputPattern,
    @JsonProperty("result_set")
    Map<String, Object> resultSet,
    @JsonProperty("search_context")
    Map<String, Object> searchContext,
    @JsonProperty("effective_search_options")
    ChartSearchEffectiveOptions effectiveSearchOptions,
    @JsonProperty("effective_search_options_hash")
    String effectiveSearchOptionsHash,
    Query query,
    @JsonProperty("search_options")
    SearchOptions searchOptions,
    List<Warning> warnings,
    @JsonProperty("missing_fields")
    List<String> missingFields,
    List<Result> results
) {

    public SearchEngineSearchResponse(
        String status,
        String requestId,
        String searchProfile,
        String querySource,
        ChartSearchInputPattern inputPattern,
        Map<String, Object> resultSet,
        Map<String, Object> searchContext,
        Query query,
        SearchOptions searchOptions,
        List<Warning> warnings,
        List<String> missingFields,
        List<Result> results
    ) {
        this(
            status,
            requestId,
            searchProfile,
            querySource,
            inputPattern,
            resultSet,
            searchContext,
            null,
            null,
            query,
            searchOptions,
            warnings,
            missingFields,
            results
        );
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Warning(
        String code,
        String message
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Query(
        String symbol,
        String interval,
        @JsonProperty("range_start")
        Instant rangeStart,
        @JsonProperty("range_end")
        Instant rangeEnd,
        @JsonProperty("detected_candle_count")
        Integer detectedCandleCount,
        @JsonProperty("search_profile")
        String searchProfile,
        @JsonProperty("window_size")
        Integer windowSize,
        @JsonProperty("query_raw_window_size")
        Integer queryRawWindowSize,
        @JsonProperty("embedding_resolution")
        Integer embeddingResolution,
        @JsonProperty("distance_metric")
        String distanceMetric,
        @JsonProperty("feature_version")
        String featureVersion
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record SearchOptions(
        @JsonProperty("search_profile")
        String searchProfile,
        String interval,
        @JsonProperty("window_size")
        Integer windowSize,
        @JsonProperty("query_raw_window_size")
        Integer queryRawWindowSize,
        @JsonProperty("embedding_resolution")
        Integer embeddingResolution,
        @JsonProperty("candidate_raw_window_sizes")
        List<Integer> candidateRawWindowSizes,
        @JsonProperty("distance_metric")
        String distanceMetric,
        @JsonProperty("top_k")
        Integer topK,
        Filters filters,
        @JsonProperty("rerank_weights")
        RerankWeights rerankWeights
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Filters(
        @JsonProperty("market_types")
        List<String> marketTypes,
        @JsonProperty("timeframe_mode")
        String timeframeMode,
        @JsonProperty("symbol_mode")
        String symbolMode,
        @JsonProperty("asset_scope")
        String assetScope,
        @JsonProperty("instrument_type_scope")
        String instrumentTypeScope,
        @JsonProperty("product_form_scope")
        String productFormScope,
        @JsonProperty("start_time_from")
        Instant startTimeFrom,
        @JsonProperty("end_time_to")
        Instant endTimeTo,
        @JsonProperty("exclude_symbols")
        List<String> excludeSymbols,
        @JsonProperty("min_avg_quote_volume")
        BigDecimal minAvgQuoteVolume,
        @JsonProperty("min_max_quote_volume")
        BigDecimal minMaxQuoteVolume,
        @JsonProperty("min_total_quote_volume")
        BigDecimal minTotalQuoteVolume,
        @JsonProperty("min_volume_spike_ratio")
        BigDecimal minVolumeSpikeRatio
    ) {

        public Filters(
            List<String> marketTypes,
            String timeframeMode,
            String symbolMode,
            String assetScope,
            String instrumentTypeScope,
            Instant startTimeFrom,
            Instant endTimeTo,
            List<String> excludeSymbols,
            BigDecimal minAvgQuoteVolume,
            BigDecimal minMaxQuoteVolume,
            BigDecimal minTotalQuoteVolume,
            BigDecimal minVolumeSpikeRatio
        ) {
            this(
                marketTypes,
                timeframeMode,
                symbolMode,
                assetScope,
                instrumentTypeScope,
                null,
                startTimeFrom,
                endTimeTo,
                excludeSymbols,
                minAvgQuoteVolume,
                minMaxQuoteVolume,
                minTotalQuoteVolume,
                minVolumeSpikeRatio
            );
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record RerankWeights(
        @JsonProperty("price_shape")
        Double priceShape,
        @JsonProperty("candle_shape")
        Double candleShape,
        Double wick,
        Double volatility,
        @JsonProperty("volume_pattern")
        Double volumePattern,
        @JsonProperty("relative_turning_point")
        Double relativeTurningPoint,
        @JsonProperty("time_scale_penalty")
        Double timeScalePenalty
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Result(
        Integer rank,
        Double similarityScore,
        CandidateListingDto candidateListing,
        ChartTarget chartTarget,
        String symbol,
        String interval,
        @JsonProperty("start_time")
        Instant startTime,
        @JsonProperty("end_time")
        Instant endTime,
        Window window,
        Double distance,
        Double score,
        Scores scores,
        Metadata metadata,
        @JsonProperty("chart_data_ref")
        String chartDataRef,
        String explanation
    ) {

        public Result {
            if (
                candidateListing != null
                    && chartTarget != null
                    && candidateListing.listingId() != null
                    && chartTarget.listingId() != null
                    && !candidateListing.listingId().equals(chartTarget.listingId())
            ) {
                throw new IllegalArgumentException(
                    "candidateListing.listingId must match chartTarget.listingId."
                );
            }
        }

        public Result(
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
            this(
                rank,
                score,
                null,
                null,
                symbol,
                interval,
                startTime,
                endTime,
                window,
                distance,
                score,
                scores,
                metadata,
                chartDataRef,
                explanation
            );
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record ChartTarget(
        String listingId,
        String timeframe,
        Long startTime,
        Long endTime,
        Long highlightStartTime,
        Long highlightEndTime
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Window(
        @JsonProperty("search_profile")
        String searchProfile,
        @JsonProperty("window_size")
        Integer windowSize,
        @JsonProperty("raw_window_size")
        Integer rawWindowSize,
        @JsonProperty("embedding_resolution")
        Integer embeddingResolution,
        @JsonProperty("time_scale_ratio")
        Double timeScaleRatio
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Scores(
        Double total,
        @JsonProperty("price_shape")
        Double priceShape,
        @JsonProperty("candle_shape")
        Double candleShape,
        Double wick,
        Double volatility,
        @JsonProperty("volume_pattern")
        Double volumePattern,
        @JsonProperty("relative_turning_point")
        Double relativeTurningPoint,
        @JsonProperty("time_scale_penalty")
        Double timeScalePenalty
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Metadata(
        @JsonProperty("market_type")
        String marketType,
        @JsonProperty("price_change_pct")
        Double priceChangePct,
        Double volatility,
        @JsonProperty("avg_quote_volume")
        BigDecimal avgQuoteVolume,
        @JsonProperty("max_quote_volume")
        BigDecimal maxQuoteVolume,
        @JsonProperty("total_quote_volume")
        BigDecimal totalQuoteVolume,
        @JsonProperty("volume_spike_ratio")
        Double volumeSpikeRatio,
        @JsonProperty("volume_trend_slope")
        Double volumeTrendSlope,
        @JsonProperty("feature_version")
        String featureVersion
    ) {
    }
}
