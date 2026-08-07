package wcwdfu.weasel.search.service;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.infra.CandidateListingDto;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;

final class ChartSearchResultPayloadMapper {

    private static final int CHART_PREVIEW_LIMIT = 4;

    private ChartSearchResultPayloadMapper() {
    }

    static Map<String, Object> summary(SearchEngineSearchResponse response, int resultCount) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("status", response.status());
        summary.put("requestId", response.requestId());
        summary.put("searchProfile", response.searchProfile());
        summary.put("querySource", response.querySource());
        summary.put("resultCount", resultCount);
        summary.put("topScore", topScore(response));
        return summary;
    }

    static Map<String, Object> resultSet(
        SearchEngineSearchResponse response,
        int resultCount,
        Map<String, Object> summary
    ) {
        if (response.resultSet() != null && !response.resultSet().isEmpty()) {
            validateCandidateListingInvariant(response.resultSet());
            Map<String, Object> resultSet = new LinkedHashMap<>(response.resultSet());
            resultSet.putIfAbsent("resultCount", resultCount);
            resultSet.putIfAbsent("chartPreviewLimit", CHART_PREVIEW_LIMIT);
            resultSet.putIfAbsent("summary", summary);
            return resultSet;
        }
        Map<String, Object> resultSet = new LinkedHashMap<>();
        resultSet.put("status", response.status());
        resultSet.put("searchProfile", response.searchProfile());
        resultSet.put("querySource", response.querySource());
        resultSet.put("resultCount", resultCount);
        resultSet.put("chartPreviewLimit", CHART_PREVIEW_LIMIT);
        resultSet.put("warnings", warningCodes(response.warnings()));
        resultSet.put("missingFields", listOrEmpty(response.missingFields()));
        resultSet.put("query", query(response.query()));
        resultSet.put("appliedOptions", searchOptions(response.searchOptions()));
        resultSet.put("results", results(response.results()));
        resultSet.put("summary", summary);
        return resultSet;
    }

    static int resultCount(SearchEngineSearchResponse response) {
        if (response.resultSet() != null) {
            Object value = response.resultSet().get("resultCount");
            if (value instanceof Number number) {
                return number.intValue();
            }
        }
        return response.results() == null ? 0 : response.results().size();
    }

    static ChartSearchInputPattern inputPattern(SearchEngineSearchResponse response) {
        return response.inputPattern();
    }

    static Map<String, Object> searchContext(SearchEngineSearchResponse response) {
        return response.searchContext();
    }

    static Map<String, Object> queryFeature(SearchEngineSearchResponse response) {
        Map<String, Object> queryFeature = new LinkedHashMap<>();
        queryFeature.put("querySource", response.querySource());
        queryFeature.put("query", query(response.query()));
        queryFeature.put("appliedOptions", searchOptions(response.searchOptions()));
        queryFeature.put("warnings", warnings(response.warnings()));
        queryFeature.put("missingFields", listOrEmpty(response.missingFields()));
        return queryFeature;
    }

    private static Map<String, Object> query(SearchEngineSearchResponse.Query query) {
        if (query == null) {
            return Map.of();
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("symbol", query.symbol());
        value.put("interval", query.interval());
        value.put("rangeStart", query.rangeStart());
        value.put("rangeEnd", query.rangeEnd());
        value.put("detectedCandleCount", query.detectedCandleCount());
        value.put("searchProfile", query.searchProfile());
        value.put("windowSize", query.windowSize());
        value.put("distanceMetric", query.distanceMetric());
        value.put("featureVersion", query.featureVersion());
        return value;
    }

    private static Map<String, Object> searchOptions(SearchEngineSearchResponse.SearchOptions options) {
        if (options == null) {
            return Map.of();
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("searchProfile", options.searchProfile());
        value.put("interval", options.interval());
        value.put("windowSize", options.windowSize());
        value.put("distanceMetric", options.distanceMetric());
        value.put("topK", options.topK());
        value.put("filters", filters(options.filters()));
        value.put("rerankWeights", rerankWeights(options.rerankWeights()));
        return value;
    }

    private static Map<String, Object> filters(SearchEngineSearchResponse.Filters filters) {
        if (filters == null) {
            return Map.of();
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("marketTypes", listOrEmpty(filters.marketTypes()));
        value.put("timeframeMode", filters.timeframeMode());
        value.put("symbolMode", filters.symbolMode());
        value.put("assetScope", filters.assetScope());
        value.put("instrumentTypeScope", filters.instrumentTypeScope());
        value.put("productFormScope", filters.productFormScope());
        value.put("startTimeFrom", filters.startTimeFrom());
        value.put("endTimeTo", filters.endTimeTo());
        value.put("excludeSymbols", listOrEmpty(filters.excludeSymbols()));
        value.put("minAvgQuoteVolume", filters.minAvgQuoteVolume());
        value.put("minMaxQuoteVolume", filters.minMaxQuoteVolume());
        value.put("minTotalQuoteVolume", filters.minTotalQuoteVolume());
        value.put("minVolumeSpikeRatio", filters.minVolumeSpikeRatio());
        return value;
    }

    private static Map<String, Object> rerankWeights(SearchEngineSearchResponse.RerankWeights weights) {
        if (weights == null) {
            return Map.of();
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("priceShape", weights.priceShape());
        value.put("candleShape", weights.candleShape());
        value.put("wick", weights.wick());
        value.put("volumePattern", weights.volumePattern());
        value.put("volatility", weights.volatility());
        return value;
    }

    private static List<Map<String, Object>> results(List<SearchEngineSearchResponse.Result> results) {
        if (results == null || results.isEmpty()) {
            return List.of();
        }
        return results.stream()
            .map(ChartSearchResultPayloadMapper::result)
            .toList();
    }

    private static Map<String, Object> result(SearchEngineSearchResponse.Result result) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("rank", result.rank());
        value.put("interval", result.interval());
        value.put("startTime", result.startTime());
        value.put("endTime", result.endTime());
        value.put("distance", result.distance());
        value.put("score", result.score());
        value.put("similarityScore", similarityScore(result));
        value.put("candidateListing", candidateListing(result.candidateListing()));
        value.put("chartDataRef", result.chartDataRef());
        value.put("chartTarget", chartTarget(result));
        value.put("window", window(result));
        value.put("scores", scores(result.scores()));
        value.put("metadata", metadata(result.metadata()));
        value.put("explanation", result.explanation());
        return value;
    }

    private static Map<String, Object> candidateListing(CandidateListingDto candidateListing) {
        if (candidateListing == null) {
            return Map.of();
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("listingId", candidateListing.listingId());
        value.put("symbol", candidateListing.symbol());
        value.put("displayName", candidateListing.displayName());
        value.put("assetClass", candidateListing.assetClass());
        value.put("exchange", candidateListing.exchange());
        value.put("marketType", candidateListing.marketType());
        value.put("instrumentType", candidateListing.instrumentType());
        value.put("productForm", candidateListing.productForm());
        value.put("dataProvider", candidateListing.dataProvider());
        value.put("currency", candidateListing.currency());
        return value;
    }

    private static Map<String, Object> chartTarget(SearchEngineSearchResponse.Result result) {
        if (result.chartTarget() != null) {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("listingId", result.chartTarget().listingId());
            value.put("timeframe", result.chartTarget().timeframe());
            value.put("startTime", result.chartTarget().startTime());
            value.put("endTime", result.chartTarget().endTime());
            value.put("highlightStartTime", result.chartTarget().highlightStartTime());
            value.put("highlightEndTime", result.chartTarget().highlightEndTime());
            return value;
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put(
            "listingId",
            result.candidateListing() == null ? null : result.candidateListing().listingId()
        );
        value.put("timeframe", result.interval());
        value.put("startTime", epochSecond(result.startTime()));
        value.put("endTime", epochSecond(result.endTime()));
        value.put("highlightStartTime", epochSecond(result.startTime()));
        value.put("highlightEndTime", epochSecond(result.endTime()));
        value.put("chartDataRef", result.chartDataRef());
        return value;
    }

    private static Long epochSecond(java.time.Instant instant) {
        return instant == null ? null : instant.getEpochSecond();
    }

    private static Map<String, Object> window(SearchEngineSearchResponse.Result result) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("startTime", epochSecond(result.startTime()));
        value.put("endTime", epochSecond(result.endTime()));
        if (result.window() != null) {
            value.put("searchProfile", result.window().searchProfile());
            value.put("windowSize", result.window().windowSize());
        }
        return value;
    }

    private static Map<String, Object> scores(SearchEngineSearchResponse.Scores scores) {
        if (scores == null) {
            return Map.of();
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("total", scores.total());
        value.put("priceShape", scores.priceShape());
        value.put("candleShape", scores.candleShape());
        value.put("wick", scores.wick());
        value.put("volumePattern", scores.volumePattern());
        value.put("volatility", scores.volatility());
        return value;
    }

    private static Map<String, Object> metadata(SearchEngineSearchResponse.Metadata metadata) {
        if (metadata == null) {
            return Map.of();
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("marketType", metadata.marketType());
        value.put("priceChangePct", metadata.priceChangePct());
        value.put("volatility", metadata.volatility());
        value.put("avgQuoteVolume", metadata.avgQuoteVolume());
        value.put("maxQuoteVolume", metadata.maxQuoteVolume());
        value.put("totalQuoteVolume", metadata.totalQuoteVolume());
        value.put("volumeSpikeRatio", metadata.volumeSpikeRatio());
        value.put("volumeTrendSlope", metadata.volumeTrendSlope());
        value.put("featureVersion", metadata.featureVersion());
        return value;
    }

    private static Double topScore(SearchEngineSearchResponse response) {
        if (response.results() == null || response.results().isEmpty()) {
            return null;
        }
        return similarityScore(response.results().get(0));
    }

    private static Double similarityScore(SearchEngineSearchResponse.Result result) {
        return result.similarityScore() == null ? result.score() : result.similarityScore();
    }

    private static void validateCandidateListingInvariant(Map<String, Object> resultSet) {
        Object resultsValue = resultSet.get("results");
        if (!(resultsValue instanceof List<?> results)) {
            return;
        }
        for (Object resultValue : results) {
            if (!(resultValue instanceof Map<?, ?> result)) {
                continue;
            }
            String candidateListingId = nestedString(result.get("candidateListing"), "listingId");
            String chartTargetListingId = nestedString(result.get("chartTarget"), "listingId");
            if (
                candidateListingId != null
                    && chartTargetListingId != null
                    && !candidateListingId.equals(chartTargetListingId)
            ) {
                throw new IllegalArgumentException(
                    "candidateListing.listingId must match chartTarget.listingId."
                );
            }
        }
    }

    private static String nestedString(Object value, String key) {
        if (!(value instanceof Map<?, ?> map)) {
            return null;
        }
        Object nestedValue = map.get(key);
        return nestedValue instanceof String stringValue ? stringValue : null;
    }

    private static List<String> warningCodes(List<SearchEngineSearchResponse.Warning> warnings) {
        if (warnings == null || warnings.isEmpty()) {
            return List.of();
        }
        return warnings.stream()
            .map(SearchEngineSearchResponse.Warning::code)
            .filter(java.util.Objects::nonNull)
            .toList();
    }

    private static List<Map<String, Object>> warnings(List<SearchEngineSearchResponse.Warning> warnings) {
        if (warnings == null || warnings.isEmpty()) {
            return List.of();
        }
        return warnings.stream()
            .map(ChartSearchResultPayloadMapper::warning)
            .toList();
    }

    private static Map<String, Object> warning(SearchEngineSearchResponse.Warning warning) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("code", warning.code());
        value.put("message", warning.message());
        return value;
    }

    private static <T> List<T> listOrEmpty(List<T> values) {
        return values == null ? List.of() : values;
    }
}
