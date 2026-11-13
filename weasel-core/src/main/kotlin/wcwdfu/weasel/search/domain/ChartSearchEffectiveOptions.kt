package wcwdfu.weasel.search.domain

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import java.math.BigDecimal
import java.time.Instant

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = false)
@kotlin.jvm.JvmRecord
data class ChartSearchEffectiveOptions(
    @get:JsonProperty("search_profile") @param:JsonProperty("search_profile") val searchProfile: String?,
    @get:JsonProperty("window_size") @param:JsonProperty("window_size") val windowSize: Int?,
    @get:JsonProperty("distance_metric") @param:JsonProperty("distance_metric") val distanceMetric: String?,
    @get:JsonProperty("top_k") @param:JsonProperty("top_k") val topK: Int?,
    val filters: Filters?,
    @get:JsonProperty("rerank_weights") @param:JsonProperty("rerank_weights") val rerankWeights: RerankWeights?
) {
    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class Filters(
        @get:JsonProperty("market_types") @param:JsonProperty("market_types") val marketTypes: MutableList<String>?,
        @get:JsonProperty("timeframe_mode") @param:JsonProperty("timeframe_mode") val timeframeMode: String?,
        @get:JsonProperty("symbol_mode") @param:JsonProperty("symbol_mode") val symbolMode: String?,
        @get:JsonProperty("asset_scope") @param:JsonProperty("asset_scope") val assetScope: String?,
        @get:JsonProperty("instrument_type_scope") @param:JsonProperty("instrument_type_scope") val instrumentTypeScope: String?,
        @get:JsonProperty("product_form_scope") @param:JsonProperty("product_form_scope") val productFormScope: String?,
        @get:JsonProperty("start_time_from") @param:JsonProperty("start_time_from") val startTimeFrom: Instant?,
        @get:JsonProperty("end_time_to") @param:JsonProperty("end_time_to") val endTimeTo: Instant?,
        @get:JsonProperty("exclude_symbols") @param:JsonProperty("exclude_symbols") val excludeSymbols: MutableList<String>?,
        @get:JsonProperty("min_avg_quote_volume") @param:JsonProperty("min_avg_quote_volume") val minAvgQuoteVolume: BigDecimal?,
        @get:JsonProperty("min_max_quote_volume") @param:JsonProperty("min_max_quote_volume") val minMaxQuoteVolume: BigDecimal?,
        @get:JsonProperty("min_total_quote_volume") @param:JsonProperty("min_total_quote_volume") val minTotalQuoteVolume: BigDecimal?,
        @get:JsonProperty("min_volume_spike_ratio") @param:JsonProperty("min_volume_spike_ratio") val minVolumeSpikeRatio: BigDecimal?
    )

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class RerankWeights(
        @get:JsonProperty("price_shape") @param:JsonProperty("price_shape") val priceShape: Double?,
        @get:JsonProperty("candle_shape") @param:JsonProperty("candle_shape") val candleShape: Double?,
        val wick: Double?,
        @get:JsonProperty("volume_pattern") @param:JsonProperty("volume_pattern") val volumePattern: Double?,
        val volatility: Double?
    )
}
