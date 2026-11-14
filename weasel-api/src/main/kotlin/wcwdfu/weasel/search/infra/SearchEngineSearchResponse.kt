package wcwdfu.weasel.search.infra

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions
import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import java.math.BigDecimal
import java.time.Instant

@JsonIgnoreProperties(ignoreUnknown = false)
@kotlin.jvm.JvmRecord
data class SearchEngineSearchResponse(
    val status: String?,
    @get:JsonProperty("request_id") @param:JsonProperty("request_id") val requestId: String?,
    @get:JsonProperty("search_profile") @param:JsonProperty("search_profile") val searchProfile: String?,
    @get:JsonProperty("query_source") @param:JsonProperty("query_source") val querySource: String?,
    @get:JsonProperty("input_pattern") @param:JsonProperty("input_pattern") val inputPattern: ChartSearchInputPattern?,
    @get:JsonProperty("result_set") @param:JsonProperty("result_set") val resultSet: MutableMap<String, Any?>?,
    @get:JsonProperty("search_context") @param:JsonProperty("search_context") val searchContext: MutableMap<String, Any?>?,
    @get:JsonProperty("effective_search_options") @param:JsonProperty("effective_search_options") val effectiveSearchOptions: ChartSearchEffectiveOptions?,
    @get:JsonProperty("effective_search_options_hash") @param:JsonProperty("effective_search_options_hash") val effectiveSearchOptionsHash: String?,
    val query: Query?,
    @get:JsonProperty("search_options") @param:JsonProperty("search_options") val searchOptions: SearchOptions?,
    val warnings: List<Warning?>?,
    @get:JsonProperty("missing_fields") @param:JsonProperty("missing_fields") val missingFields: MutableList<String>?,
    val results: MutableList<Result>?
) {
    constructor(
        status: String?,
        requestId: String?,
        searchProfile: String?,
        querySource: String?,
        inputPattern: ChartSearchInputPattern?,
        resultSet: MutableMap<String, Any?>?,
        searchContext: MutableMap<String, Any?>?,
        query: Query?,
        searchOptions: SearchOptions?,
        warnings: List<Warning?>?,
        missingFields: MutableList<String>?,
        results: MutableList<Result>?
    ) : this(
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
    )

    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class Warning(
        val code: String?,
        val message: String?
    )

    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class Query(
        val symbol: String?,
        val interval: String?,
        @get:JsonProperty("range_start") @param:JsonProperty("range_start") val rangeStart: Instant?,
        @get:JsonProperty("range_end") @param:JsonProperty("range_end") val rangeEnd: Instant?,
        @get:JsonProperty("detected_candle_count") @param:JsonProperty("detected_candle_count") val detectedCandleCount: Int?,
        @get:JsonProperty("search_profile") @param:JsonProperty("search_profile") val searchProfile: String?,
        @get:JsonProperty("window_size") @param:JsonProperty("window_size") val windowSize: Int?,
        @get:JsonProperty("query_raw_window_size") @param:JsonProperty("query_raw_window_size") val queryRawWindowSize: Int?,
        @get:JsonProperty("embedding_resolution") @param:JsonProperty("embedding_resolution") val embeddingResolution: Int?,
        @get:JsonProperty("distance_metric") @param:JsonProperty("distance_metric") val distanceMetric: String?,
        @get:JsonProperty("feature_version") @param:JsonProperty("feature_version") val featureVersion: String?
    )

    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class SearchOptions(
        @get:JsonProperty("search_profile") @param:JsonProperty("search_profile") val searchProfile: String?,
        val interval: String?,
        @get:JsonProperty("window_size") @param:JsonProperty("window_size") val windowSize: Int?,
        @get:JsonProperty("query_raw_window_size") @param:JsonProperty("query_raw_window_size") val queryRawWindowSize: Int?,
        @get:JsonProperty("embedding_resolution") @param:JsonProperty("embedding_resolution") val embeddingResolution: Int?,
        @get:JsonProperty("candidate_raw_window_sizes") @param:JsonProperty("candidate_raw_window_sizes") val candidateRawWindowSizes: MutableList<Int>?,
        @get:JsonProperty("distance_metric") @param:JsonProperty("distance_metric") val distanceMetric: String?,
        @get:JsonProperty("top_k") @param:JsonProperty("top_k") val topK: Int?,
        val filters: Filters?,
        @get:JsonProperty("rerank_weights") @param:JsonProperty("rerank_weights") val rerankWeights: RerankWeights?
    )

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
    ) {
        constructor(
            marketTypes: MutableList<String>?,
            timeframeMode: String?,
            symbolMode: String?,
            assetScope: String?,
            instrumentTypeScope: String?,
            startTimeFrom: Instant?,
            endTimeTo: Instant?,
            excludeSymbols: MutableList<String>?,
            minAvgQuoteVolume: BigDecimal?,
            minMaxQuoteVolume: BigDecimal?,
            minTotalQuoteVolume: BigDecimal?,
            minVolumeSpikeRatio: BigDecimal?
        ) : this(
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
        )
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class RerankWeights(
        @get:JsonProperty("price_shape") @param:JsonProperty("price_shape") val priceShape: Double?,
        @get:JsonProperty("candle_shape") @param:JsonProperty("candle_shape") val candleShape: Double?,
        val wick: Double?,
        val volatility: Double?,
        @get:JsonProperty("volume_pattern") @param:JsonProperty("volume_pattern") val volumePattern: Double?,
        @get:JsonProperty("relative_turning_point") @param:JsonProperty("relative_turning_point") val relativeTurningPoint: Double?,
        @get:JsonProperty("time_scale_penalty") @param:JsonProperty("time_scale_penalty") val timeScalePenalty: Double?
    )

    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class Result(
        val rank: Int?,
        val similarityScore: Double?,
        val candidateListing: CandidateListingDto?,
        val chartTarget: ChartTarget?,
        val symbol: String?,
        val interval: String?,
        @param:JsonProperty(
            "start_time"
        ) val startTime: Instant?,
        @param:JsonProperty("end_time") val endTime: Instant?,
        val window: Window?,
        val distance: Double?,
        val score: Double?,
        val scores: Scores?,
        val metadata: Metadata?,
        @param:JsonProperty(
            "chart_data_ref"
        ) val chartDataRef: String?,
        val explanation: String?
    ) {
        constructor(
            rank: Int?,
            symbol: String?,
            interval: String?,
            startTime: Instant?,
            endTime: Instant?,
            window: Window?,
            distance: Double?,
            score: Double?,
            scores: Scores?,
            metadata: Metadata?,
            chartDataRef: String?,
            explanation: String?
        ) : this(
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
        )

        init {
            require(
                !(candidateListing != null && chartTarget != null && candidateListing.listingId != null && chartTarget.listingId != null && (candidateListing.listingId != chartTarget.listingId)
                        )
            ) { "candidateListing.listingId must match chartTarget.listingId." }
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class ChartTarget(
        val listingId: String?,
        val timeframe: String?,
        val startTime: Long?,
        val endTime: Long?,
        val highlightStartTime: Long?,
        val highlightEndTime: Long?
    )

    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class Window(
        @get:JsonProperty("search_profile") @param:JsonProperty("search_profile") val searchProfile: String?,
        @get:JsonProperty("window_size") @param:JsonProperty("window_size") val windowSize: Int?,
        @get:JsonProperty("raw_window_size") @param:JsonProperty("raw_window_size") val rawWindowSize: Int?,
        @get:JsonProperty("embedding_resolution") @param:JsonProperty("embedding_resolution") val embeddingResolution: Int?,
        @get:JsonProperty("time_scale_ratio") @param:JsonProperty("time_scale_ratio") val timeScaleRatio: Double?
    )

    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class Scores(
        val total: Double?,
        @get:JsonProperty("price_shape") @param:JsonProperty("price_shape") val priceShape: Double?,
        @get:JsonProperty("candle_shape") @param:JsonProperty("candle_shape") val candleShape: Double?,
        val wick: Double?,
        val volatility: Double?,
        @get:JsonProperty("volume_pattern") @param:JsonProperty("volume_pattern") val volumePattern: Double?,
        @get:JsonProperty("relative_turning_point") @param:JsonProperty("relative_turning_point") val relativeTurningPoint: Double?,
        @get:JsonProperty("time_scale_penalty") @param:JsonProperty("time_scale_penalty") val timeScalePenalty: Double?
    )

    @JsonIgnoreProperties(ignoreUnknown = false)
    @kotlin.jvm.JvmRecord
    data class Metadata(
        @get:JsonProperty("market_type") @param:JsonProperty("market_type") val marketType: String?,
        @get:JsonProperty("price_change_pct") @param:JsonProperty("price_change_pct") val priceChangePct: Double?,
        val volatility: Double?,
        @get:JsonProperty("avg_quote_volume") @param:JsonProperty("avg_quote_volume") val avgQuoteVolume: BigDecimal?,
        @get:JsonProperty("max_quote_volume") @param:JsonProperty("max_quote_volume") val maxQuoteVolume: BigDecimal?,
        @get:JsonProperty("total_quote_volume") @param:JsonProperty("total_quote_volume") val totalQuoteVolume: BigDecimal?,
        @get:JsonProperty("volume_spike_ratio") @param:JsonProperty("volume_spike_ratio") val volumeSpikeRatio: Double?,
        @get:JsonProperty("volume_trend_slope") @param:JsonProperty("volume_trend_slope") val volumeTrendSlope: Double?,
        @get:JsonProperty("feature_version") @param:JsonProperty("feature_version") val featureVersion: String?
    )
}
