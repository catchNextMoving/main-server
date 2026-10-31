package wcwdfu.weasel.search.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = false)
public record ChartSearchEffectiveOptions(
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
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = false)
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
