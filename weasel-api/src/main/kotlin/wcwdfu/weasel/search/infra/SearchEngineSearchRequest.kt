package wcwdfu.weasel.search.infra

import wcwdfu.weasel.common.text.isJavaBlank

import com.fasterxml.jackson.annotation.JsonProperty
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions
import wcwdfu.weasel.search.domain.ChartSearchMarketScope
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchSourceChart
import wcwdfu.weasel.search.domain.ChartSearchSourceDateRange

import com.fasterxml.jackson.annotation.JsonInclude
import wcwdfu.weasel.search.domain.*
import wcwdfu.weasel.user.account.domain.AccountTier
import java.math.BigDecimal
import java.time.Instant
import java.util.*

@JsonInclude(JsonInclude.Include.NON_NULL)
@kotlin.jvm.JvmRecord
data class SearchEngineSearchRequest(
    @get:JsonProperty("request_id") @param:JsonProperty("request_id") val requestId: String?,
    @get:JsonProperty("account_tier") @param:JsonProperty("account_tier") val accountTier: AccountTier?,
    @get:JsonProperty("search_pipeline_version") @param:JsonProperty("search_pipeline_version") val searchPipelineVersion: String?,
    @get:JsonProperty("thread_id") @param:JsonProperty("thread_id") val threadId: String?,
    @get:JsonProperty("user_message_id") @param:JsonProperty("user_message_id") val userMessageId: String?,
    @get:JsonProperty("image_ref") @param:JsonProperty("image_ref") val imageRef: String?,
    @get:JsonProperty("prompt_text") @param:JsonProperty("prompt_text") val promptText: String?,
    val symbol: String?,
    val interval: String?,
    @get:JsonProperty("date_range") @param:JsonProperty("date_range") val dateRange: DateRange?,
    val sourceChart: ChartSearchSourceChart?,
    @get:JsonProperty("search_options") @param:JsonProperty("search_options") val searchOptions: ChartSearchEffectiveOptions?
) {
    @kotlin.jvm.JvmRecord
    data class DateRange(
        @get:JsonProperty("start_time") @param:JsonProperty("start_time") val startTime: Instant?,
        @get:JsonProperty("end_time") @param:JsonProperty("end_time") val endTime: Instant?
    )

    companion object {
        private const val DEFAULT_SEARCH_PROFILE = "fixed_window"
        private const val DEFAULT_DISTANCE_METRIC = "l2"

        fun forGuest(requestId: String?, engineId: String?): SearchEngineSearchRequest {
            val filters = ChartSearchEffectiveOptions.Filters(
                mutableListOf<String>(), "EXACT_TIMEFRAME", "ANY_SYMBOL", "ANY_ASSET_CLASS", "ANY", "ANY",
                null, null, mutableListOf<String>(), null, null, null, null
            )
            return SearchEngineSearchRequest(
                requestId, AccountTier.FREE, engineId, null, null, null, null, null, null, null, null,
                searchOptions(engineId, java.util.Map.of<String, Any?>(), 20, filters)
            )
        }

        fun from(request: ChartSearchRequest): SearchEngineSearchRequest {
            val settings: MutableMap<String, Any?> = settings(request)
            return SearchEngineSearchRequest(
                stringId(request.id),
                request.accountTier,
                request.searchEngineId,
                stringId(request.thread!!.id),
                stringId(request.userMessage!!.id),
                stringId(request.getImageAttachment().id),
                request.promptText,
                uppercaseBlankToNull(request.symbolText),
                if (request.timeframe == null) null else request.timeframe!!.code,
                dateRange(settings),
                sourceChart(settings),
                searchOptions(request, settings)
            )
        }

        private fun sourceChart(settings: MutableMap<String, Any?>?): ChartSearchSourceChart? {
            val sourceChart: MutableMap<String, Any?> = mapValue(value(settings, "sourceChart", "source_chart"))
            if (sourceChart.isEmpty()) return null
            return ChartSearchSourceChart(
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
            )
        }

        private fun sourceDateRange(sourceChart: MutableMap<String, Any?>?): ChartSearchSourceDateRange? {
            val dateRange: MutableMap<String, Any?> = mapValue(value(sourceChart, "dateRange", "date_range"))
            if (dateRange.isEmpty()) return null
            val startTime: Instant? = instantValue(dateRange, "startTime", "start_time")
            val endTime: Instant? = instantValue(dateRange, "endTime", "end_time")
            if (startTime == null && endTime == null) return null
            return ChartSearchSourceDateRange(startTime, endTime)
        }

        private fun searchOptions(
            request: ChartSearchRequest,
            settings: MutableMap<String, Any?>?
        ): ChartSearchEffectiveOptions {
            return searchOptions(
                request.searchEngineId,
                settings,
                request.resultLimit,
                filters(request, settings)
            )
        }

        private fun searchOptions(
            engineId: String?,
            settings: MutableMap<String, Any?>?,
            resultLimit: Int,
            filters: ChartSearchEffectiveOptions.Filters?
        ): ChartSearchEffectiveOptions {
            return ChartSearchEffectiveOptions(
                stringValue(settings, DEFAULT_SEARCH_PROFILE, "search_options", "searchProfile", "search_profile"),
                optionalIntValue(settings, "search_options", "windowSize", "window_size"),
                stringValue(settings, DEFAULT_DISTANCE_METRIC, "search_options", "distanceMetric", "distance_metric"),
                intValue(settings, resultLimit, "search_options", "topK", "top_k"),
                filters,
                rerankWeights(engineId, settings)
            )
        }

        private fun filters(
            request: ChartSearchRequest,
            settings: MutableMap<String, Any?>?
        ): ChartSearchEffectiveOptions.Filters {
            val filters: MutableMap<String, Any?> = mapValue(nestedValue(settings, "search_options", "filters"))
            return ChartSearchEffectiveOptions.Filters(
                marketTypes(request),
                request.timeframeMode!!.name,
                request.symbolMode!!.name,
                request.assetScope!!.name,
                request.instrumentTypeScope!!.name,
                request.productFormScope!!.name,
                instantValue(filters, "startTimeFrom", "start_time_from"),
                instantValue(filters, "endTimeTo", "end_time_to"),
                stringListValue(filters, "excludeSymbols", "exclude_symbols"),
                decimalValue(filters, "minAvgQuoteVolume", "min_avg_quote_volume"),
                decimalValue(filters, "minMaxQuoteVolume", "min_max_quote_volume"),
                decimalValue(filters, "minTotalQuoteVolume", "min_total_quote_volume"),
                decimalValue(filters, "minVolumeSpikeRatio", "min_volume_spike_ratio")
            )
        }

        private fun rerankWeights(
            engineId: String?,
            settings: MutableMap<String, Any?>?
        ): ChartSearchEffectiveOptions.RerankWeights? {
            val weights: MutableMap<String, Any?> = mapValue(
                nestedValue(settings, "search_options", "rerankWeights", "rerank_weights")
            )
            val useEngineDefaults = "v2" == engineId
            if (useEngineDefaults && weights.isEmpty()) return null
            val defaults = if (useEngineDefaults)
                ChartSearchEffectiveOptions.RerankWeights(null, null, null, null, null)
            else
                ChartSearchEffectiveOptions.RerankWeights(0.3, 0.3, 0.2, 0.15, 0.05)
            return ChartSearchEffectiveOptions.RerankWeights(
                doubleValue(weights, defaults.priceShape, "priceShape", "price_shape"),
                doubleValue(weights, defaults.candleShape, "candleShape", "candle_shape"),
                doubleValue(weights, defaults.wick, "wick"),
                doubleValue(weights, defaults.volumePattern, "volumePattern", "volume_pattern"),
                doubleValue(weights, defaults.volatility, "volatility")
            )
        }

        private fun dateRange(settings: MutableMap<String, Any?>?): DateRange? {
            val dateRange: MutableMap<String, Any?> = mapValue(value(settings, "dateRange", "date_range"))
            if (dateRange.isEmpty()) return null
            val startTime: Instant? = instantValue(dateRange, "startTime", "start_time")
            val endTime: Instant? = instantValue(dateRange, "endTime", "end_time")
            if (startTime == null && endTime == null) return null
            return DateRange(startTime, endTime)
        }

        private fun marketTypes(request: ChartSearchRequest): MutableList<String> {
            val marketScope = request.marketScope
            if (marketScope == null || marketScope == ChartSearchMarketScope.FUTURES_AND_SPOT) {
                return mutableListOf<String>()
            }
            return when (marketScope) {
                ChartSearchMarketScope.FUTURES_ONLY -> mutableListOf<String>("USD_M_FUTURES")
                ChartSearchMarketScope.SPOT_ONLY -> mutableListOf<String>("SPOT")
                ChartSearchMarketScope.FUTURES_AND_SPOT -> mutableListOf<String>()
            }
        }

        private fun settings(request: ChartSearchRequest): MutableMap<String, Any?> {
            val settings = request.searchSettingsJson
            return if (settings == null) java.util.Map.of<String, Any?>() else settings
        }

        private fun value(values: MutableMap<String, Any?>?, vararg keys: String?): Any? {
            if (values == null || values.isEmpty()) return null
            for (key in keys) {
                if (values.containsKey(key)) return values.get(key)
            }
            return null
        }

        private fun mapValue(value: Any?): MutableMap<String, Any?> {
            if (value is MutableMap<*, *>) {
                val values: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
                value.forEach { (key: Any?, mapValue: Any?) ->
                    if (key is String) values.put(key, mapValue)
                }
                return values
            }
            return java.util.Map.of<String, Any?>()
        }

        private fun stringValue(
            values: MutableMap<String, Any?>?,
            defaultValue: String?,
            vararg keys: String?
        ): String? {
            val value: Any? = nestedValue(values, *keys)
            if (value is String && !value.isJavaBlank()) return value
            return defaultValue
        }

        private fun intValue(values: MutableMap<String, Any?>?, defaultValue: Int, vararg keys: String?): Int {
            val value: Any? = nestedValue(values, *keys)
            if (value is Number) return value.toInt()
            return defaultValue
        }

        private fun nullableStringValue(values: MutableMap<String, Any?>?, vararg keys: String?): String? {
            val value: Any? = value(values, *keys)
            if (value is String && !value.isJavaBlank()) return value
            return null
        }

        private fun optionalIntValue(values: MutableMap<String, Any?>?, vararg keys: String?): Int? {
            val value: Any? = nestedValue(values, *keys)
            if (value is Number) return value.toInt()
            return null
        }

        private fun nestedValue(values: MutableMap<String, Any?>?, vararg keys: String?): Any? {
            if (keys.size == 0) return null
            if (keys.size > 1 && ("search_options" == keys[0] || "searchOptions" == keys[0])) {
                val nested: MutableMap<String, Any?> = mapValue(value(values, "search_options", "searchOptions"))
                val nestedValue: Any? = value(nested, *Arrays.copyOfRange<String?>(keys, 1, keys.size))
                if (nestedValue != null) return nestedValue
            }
            return value(values, *keys)
        }

        private fun instantValue(values: MutableMap<String, Any?>?, vararg keys: String?): Instant? {
            val value: Any? = value(values, *keys)
            if (value is Instant) return value
            if (value is String && !value.isJavaBlank()) return Instant.parse(value)
            return null
        }

        private fun decimalValue(values: MutableMap<String, Any?>?, vararg keys: String?): BigDecimal? {
            val value: Any? = value(values, *keys)
            if (value is BigDecimal) return value
            if (value is Number) return BigDecimal.valueOf(value.toDouble())
            if (value is String && !value.isJavaBlank()) return BigDecimal(value)
            return null
        }

        private fun doubleValue(
            values: MutableMap<String, Any?>?,
            defaultValue: Double?,
            vararg keys: String?
        ): Double? {
            val value: Any? = value(values, *keys)
            if (value is Number) return value.toDouble()
            return defaultValue
        }

        private fun nullableDoubleValue(values: MutableMap<String, Any?>?, vararg keys: String?): Double? {
            val value: Any? = value(values, *keys)
            return if (value is Number) value.toDouble() else null
        }

        private fun booleanValue(values: MutableMap<String, Any?>?, vararg keys: String?): Boolean? {
            val value: Any? = value(values, *keys)
            return if (value is Boolean) value else null
        }

        private fun stringListValue(values: MutableMap<String, Any?>?, vararg keys: String?): MutableList<String> {
            val value: Any? = value(values, *keys)
            if (value is MutableList<*>) {
                return value.stream()
                    .filter { o: Any? -> String::class.java.isInstance(o) }
                    .map<String> { obj: Any? -> String::class.java.cast(obj) }
                    .map<String> { value: String -> uppercaseBlankToNull(value) }
                    .filter { obj: String? -> Objects.nonNull(obj) }
                    .toList()
            }
            return mutableListOf<String>()
        }

        private fun rawStringListValue(
            values: MutableMap<String, Any?>?,
            vararg keys: String?
        ): MutableList<String>? {
            val value: Any? = value(values, *keys)
            if (value is MutableList<*>) {
                return value.stream()
                    .filter { o: Any? -> String::class.java.isInstance(o) }
                    .map<String> { obj: Any? -> String::class.java.cast(obj) }
                    .toList()
            }
            return null
        }

        private fun uppercaseBlankToNull(value: String?): String? {
            if (value == null || value.isJavaBlank()) return null
            return value.trim { it <= ' ' }.uppercase()
        }

        private fun stringId(id: Long?): String? { return if (id == null) null else id.toString() }
    }
}
