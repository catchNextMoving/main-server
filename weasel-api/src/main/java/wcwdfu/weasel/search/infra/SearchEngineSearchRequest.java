package wcwdfu.weasel.search.infra;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import wcwdfu.weasel.search.domain.ChartSearchMarketScope;
import wcwdfu.weasel.search.domain.ChartSearchProductFormScope;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchSourceChart;
import wcwdfu.weasel.search.domain.ChartSearchSourceDateRange;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record SearchEngineSearchRequest(
    @JsonProperty("request_id")
    String requestId,
    @JsonProperty("thread_id")
    String threadId,
    @JsonProperty("user_message_id")
    String userMessageId,
    @JsonProperty("image_ref")
    String imageRef,
    @JsonProperty("prompt_text")
    String promptText,
    String symbol,
    String interval,
    @JsonProperty("date_range")
    DateRange dateRange,
    ChartSearchSourceChart sourceChart,
    @JsonProperty("search_options")
    SearchOptions searchOptions
) {

    private static final String DEFAULT_SEARCH_PROFILE = "fixed_window";
    private static final String DEFAULT_DISTANCE_METRIC = "l2";

    public static SearchEngineSearchRequest from(ChartSearchRequest request) {
        Map<String, Object> settings = settings(request);
        return new SearchEngineSearchRequest(
            stringId(request.getId()),
            stringId(request.getThread().getId()),
            stringId(request.getUserMessage().getId()),
            stringId(request.getImageAttachment().getId()),
            request.getPromptText(),
            uppercaseBlankToNull(request.getSymbolText()),
            request.getTimeframe() == null ? null : request.getTimeframe().getCode(),
            dateRange(settings),
            sourceChart(settings),
            searchOptions(request, settings)
        );
    }

    private static ChartSearchSourceChart sourceChart(Map<String, Object> settings) {
        Map<String, Object> sourceChart = mapValue(value(settings, "sourceChart", "source_chart"));
        if (sourceChart.isEmpty()) {
            return null;
        }
        return new ChartSearchSourceChart(
            nullableStringValue(sourceChart, "sourceType", "source_type"),
            nullableStringValue(sourceChart, "assetClass", "asset_class"),
            nullableStringValue(sourceChart, "instrumentName", "instrument_name"),
            nullableStringValue(sourceChart, "symbol"),
            nullableStringValue(sourceChart, "exchange"),
            nullableStringValue(sourceChart, "interval"),
            sourceDateRange(sourceChart),
            nullableStringValue(sourceChart, "instrumentType", "instrument_type"),
            nullableStringValue(sourceChart, "productForm", "product_form"),
            nullableStringValue(sourceChart, "chartType", "chart_type"),
            nullableDoubleValue(sourceChart, "confidence"),
            rawStringListValue(sourceChart, "visibleTimeTicks", "visible_time_ticks"),
            booleanValue(sourceChart, "dateRangeIsInferred", "date_range_is_inferred")
        );
    }

    private static ChartSearchSourceDateRange sourceDateRange(Map<String, Object> sourceChart) {
        Map<String, Object> dateRange = mapValue(value(sourceChart, "dateRange", "date_range"));
        if (dateRange.isEmpty()) {
            return null;
        }
        Instant startTime = instantValue(dateRange, "startTime", "start_time");
        Instant endTime = instantValue(dateRange, "endTime", "end_time");
        if (startTime == null && endTime == null) {
            return null;
        }
        return new ChartSearchSourceDateRange(startTime, endTime);
    }

    private static SearchOptions searchOptions(ChartSearchRequest request, Map<String, Object> settings) {
        return new SearchOptions(
            stringValue(settings, DEFAULT_SEARCH_PROFILE, "search_options", "searchProfile", "search_profile"),
            optionalIntValue(settings, "search_options", "windowSize", "window_size"),
            stringValue(settings, DEFAULT_DISTANCE_METRIC, "search_options", "distanceMetric", "distance_metric"),
            intValue(settings, request.getResultLimit(), "search_options", "topK", "top_k"),
            filters(request, settings),
            rerankWeights(settings)
        );
    }

    private static Filters filters(ChartSearchRequest request, Map<String, Object> settings) {
        Map<String, Object> filters = mapValue(value(settings, "search_options", "filters"));
        return new Filters(
            marketTypes(request),
            request.getTimeframeMode().name(),
            request.getSymbolMode().name(),
            request.getAssetScope().name(),
            request.getInstrumentTypeScope().name(),
            request.getProductFormScope().name(),
            instantValue(filters, "startTimeFrom", "start_time_from"),
            instantValue(filters, "endTimeTo", "end_time_to"),
            stringListValue(filters, "excludeSymbols", "exclude_symbols"),
            decimalValue(filters, "minAvgQuoteVolume", "min_avg_quote_volume"),
            decimalValue(filters, "minMaxQuoteVolume", "min_max_quote_volume"),
            decimalValue(filters, "minTotalQuoteVolume", "min_total_quote_volume"),
            decimalValue(filters, "minVolumeSpikeRatio", "min_volume_spike_ratio")
        );
    }

    private static RerankWeights rerankWeights(Map<String, Object> settings) {
        Map<String, Object> weights = mapValue(value(settings, "search_options", "rerankWeights", "rerank_weights"));
        if (weights.isEmpty()) {
            return new RerankWeights(0.3, 0.3, 0.2, 0.15, 0.05);
        }
        return new RerankWeights(
            doubleValue(weights, 0.3, "priceShape", "price_shape"),
            doubleValue(weights, 0.3, "candleShape", "candle_shape"),
            doubleValue(weights, 0.2, "wick"),
            doubleValue(weights, 0.15, "volumePattern", "volume_pattern"),
            doubleValue(weights, 0.05, "volatility")
        );
    }

    private static DateRange dateRange(Map<String, Object> settings) {
        Map<String, Object> dateRange = mapValue(value(settings, "dateRange", "date_range"));
        if (dateRange.isEmpty()) {
            return null;
        }
        Instant startTime = instantValue(dateRange, "startTime", "start_time");
        Instant endTime = instantValue(dateRange, "endTime", "end_time");
        if (startTime == null && endTime == null) {
            return null;
        }
        return new DateRange(startTime, endTime);
    }

    private static List<String> marketTypes(ChartSearchRequest request) {
        ChartSearchMarketScope marketScope = request.getMarketScope();
        if (marketScope == null || marketScope == ChartSearchMarketScope.FUTURES_AND_SPOT) {
            return List.of();
        }
        return switch (marketScope) {
            case FUTURES_ONLY -> List.of("USD_M_FUTURES");
            case SPOT_ONLY -> List.of("SPOT");
            case FUTURES_AND_SPOT -> List.of();
        };
    }

    private static Map<String, Object> settings(ChartSearchRequest request) {
        Map<String, Object> settings = request.getSearchSettingsJson();
        return settings == null ? Map.of() : settings;
    }

    private static Object value(Map<String, Object> values, String... keys) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        for (String key : keys) {
            if (values.containsKey(key)) {
                return values.get(key);
            }
        }
        return null;
    }

    private static Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> values = new java.util.LinkedHashMap<>();
            map.forEach((key, mapValue) -> {
                if (key instanceof String stringKey) {
                    values.put(stringKey, mapValue);
                }
            });
            return values;
        }
        return Map.of();
    }

    private static String stringValue(Map<String, Object> values, String defaultValue, String... keys) {
        Object value = nestedValue(values, keys);
        if (value instanceof String stringValue && !stringValue.isBlank()) {
            return stringValue;
        }
        return defaultValue;
    }

    private static int intValue(Map<String, Object> values, int defaultValue, String... keys) {
        Object value = nestedValue(values, keys);
        if (value instanceof Number number) {
            return number.intValue();
        }
        return defaultValue;
    }

    private static String nullableStringValue(Map<String, Object> values, String... keys) {
        Object value = value(values, keys);
        if (value instanceof String stringValue && !stringValue.isBlank()) {
            return stringValue;
        }
        return null;
    }

    private static Integer optionalIntValue(Map<String, Object> values, String... keys) {
        Object value = nestedValue(values, keys);
        if (value instanceof Number number) {
            return number.intValue();
        }
        return null;
    }

    private static Object nestedValue(Map<String, Object> values, String... keys) {
        if (keys.length == 0) {
            return null;
        }
        if (keys.length > 1 && ("search_options".equals(keys[0]) || "searchOptions".equals(keys[0]))) {
            Map<String, Object> nested = mapValue(value(values, "search_options", "searchOptions"));
            Object nestedValue = value(nested, java.util.Arrays.copyOfRange(keys, 1, keys.length));
            if (nestedValue != null) {
                return nestedValue;
            }
        }
        return value(values, keys);
    }

    private static Instant instantValue(Map<String, Object> values, String... keys) {
        Object value = value(values, keys);
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof String stringValue && !stringValue.isBlank()) {
            return Instant.parse(stringValue);
        }
        return null;
    }

    private static BigDecimal decimalValue(Map<String, Object> values, String... keys) {
        Object value = value(values, keys);
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            return BigDecimal.valueOf(number.doubleValue());
        }
        if (value instanceof String stringValue && !stringValue.isBlank()) {
            return new BigDecimal(stringValue);
        }
        return null;
    }

    private static Double doubleValue(Map<String, Object> values, double defaultValue, String... keys) {
        Object value = value(values, keys);
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return defaultValue;
    }

    private static Double nullableDoubleValue(Map<String, Object> values, String... keys) {
        Object value = value(values, keys);
        return value instanceof Number number ? number.doubleValue() : null;
    }

    private static Boolean booleanValue(Map<String, Object> values, String... keys) {
        Object value = value(values, keys);
        return value instanceof Boolean booleanValue ? booleanValue : null;
    }

    private static List<String> stringListValue(Map<String, Object> values, String... keys) {
        Object value = value(values, keys);
        if (value instanceof List<?> list) {
            return list.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .map(SearchEngineSearchRequest::uppercaseBlankToNull)
                .filter(java.util.Objects::nonNull)
                .toList();
        }
        return List.of();
    }

    private static List<String> rawStringListValue(Map<String, Object> values, String... keys) {
        Object value = value(values, keys);
        if (value instanceof List<?> list) {
            return list.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .toList();
        }
        return null;
    }

    private static String uppercaseBlankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private static String stringId(Long id) {
        return id == null ? null : String.valueOf(id);
    }

    public record DateRange(
        @JsonProperty("start_time")
        Instant startTime,
        @JsonProperty("end_time")
        Instant endTime
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SearchOptions(
        @JsonProperty("search_profile")
        String searchProfile,
        @JsonProperty("window_size")
        Integer windowSize,
        @JsonProperty("distance_metric")
        String distanceMetric,
        @JsonProperty("top_k")
        Integer topK,
        Filters filters,
        @JsonProperty("rerank_weights")
        RerankWeights rerankWeights
    ) {
    }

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
                ChartSearchProductFormScope.ANY.name(),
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

    public record RerankWeights(
        @JsonProperty("price_shape")
        Double priceShape,
        @JsonProperty("candle_shape")
        Double candleShape,
        Double wick,
        @JsonProperty("volume_pattern")
        Double volumePattern,
        Double volatility
    ) {
    }
}
