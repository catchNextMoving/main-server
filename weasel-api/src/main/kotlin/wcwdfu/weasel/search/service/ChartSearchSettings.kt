package wcwdfu.weasel.search.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.search.domain.ChartSearchAssetScope
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope
import wcwdfu.weasel.search.domain.ChartSearchProductFormScope
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode

import org.springframework.http.HttpStatus
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.domain.*

@kotlin.jvm.JvmRecord
data class ChartSearchSettings(
    val resultLimit: Int,
    val resultOffset: Int,
    val searchProfile: String?,
    val timeframeMode: ChartSearchTimeframeMode?,
    val symbolMode: ChartSearchSymbolMode?,
    val assetScope: ChartSearchAssetScope?,
    val instrumentTypeScope: ChartSearchInstrumentTypeScope?,
    val productFormScope: ChartSearchProductFormScope?,
    val searchEngineVersion: String?,
    val sourceChart: MutableMap<String, Any?>?
) {
    fun withSearchEngineVersion(resolvedVersion: String?): ChartSearchSettings {
        return ChartSearchSettings(
            resultLimit,
            resultOffset,
            searchProfile,
            timeframeMode,
            symbolMode,
            assetScope,
            instrumentTypeScope,
            productFormScope,
            resolvedVersion,
            sourceChart
        )
    }

    fun toJson(): MutableMap<String, Any?> {
        val json: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        json.put("resultLimit", resultLimit)
        json.put("resultOffset", resultOffset)
        json.put("searchProfile", searchProfile)
        json.put("timeframeMode", timeframeMode!!.name)
        json.put("symbolMode", symbolMode!!.name)
        json.put("assetScope", assetScope!!.name)
        json.put("instrumentTypeScope", instrumentTypeScope!!.name)
        json.put("productFormScope", productFormScope!!.name)
        if (searchEngineVersion != null) json.put("searchEngineVersion", searchEngineVersion)
        if (!sourceChart!!.isEmpty()) json.put("sourceChart", sourceChart)
        return json
    }

    companion object {
        private const val DEFAULT_RESULT_LIMIT = 20
        private const val DEFAULT_RESULT_OFFSET = 0

        fun from(contentJson: MutableMap<String, Any?>?): ChartSearchSettings {
            val preferences: MutableMap<String, Any?> = mapValue(
                value(contentJson, "searchPreferences"),
                "searchPreferences"
            )
            val sourceChart: MutableMap<String, Any?> = mapValue(value(contentJson, "sourceChart"), "sourceChart")
            val resultLimit: Int = resultLimit(contentJson)
            val resultOffset: Int = intValue(value(contentJson, "resultOffset"), DEFAULT_RESULT_OFFSET, "resultOffset")
            return ChartSearchSettings(
                resultLimit,
                resultOffset,
                searchProfile(preferences.get("searchProfile")),
                Companion.timeframeMode(stringValue(preferences.get("timeframeMode"), "ANY_TIMEFRAME")!!),
                Companion.symbolMode(stringValue(preferences.get("symbolMode"), "ANY_SYMBOL")!!),
                Companion.assetScope(stringValue(preferences.get("assetScope"), "ANY_ASSET_CLASS")!!),
                Companion.instrumentTypeScope(stringValue(preferences.get("instrumentTypeScope"), "ANY")!!),
                Companion.productFormScope(stringValue(preferences.get("productFormScope"), "ANY")!!),
                searchEngineVersion(preferences.get("searchEngineVersion")),
                sourceChart
            )
        }

        private fun resultLimit(contentJson: MutableMap<String, Any?>?): Int {
            val value: Any? = value(contentJson, "resultLimit")
            if (contentJson != null && contentJson.containsKey("resultLimit") && value == null) {
                throw invalidSearchPreference("resultLimit must be 10, 20, or 30.", "resultLimit", value)
            }
            val limit: Int = intValue(value, DEFAULT_RESULT_LIMIT, "resultLimit")
            if (limit != 10 && limit != 20 && limit != 30) {
                throw invalidSearchPreference("resultLimit must be 10, 20, or 30.", "resultLimit", value)
            }
            return limit
        }

        private fun searchProfile(value: Any?): String {
            val normalized: String = Companion.normalize(stringValue(value, "fixed_window")!!)
            return when (normalized) {
                "FIXED_WINDOW" -> "fixed_window"
                else -> throw invalidSearchPreference(
                    "Unsupported searchProfile. Supported values: fixed_window.",
                    "searchProfile",
                    value
                )
            }
        }

        private fun timeframeMode(value: String): ChartSearchTimeframeMode {
            return when (normalize(value)) {
                "EXACT_TIMEFRAME" -> ChartSearchTimeframeMode.EXACT_TIMEFRAME
                "SAME_TIME_UNIT" -> ChartSearchTimeframeMode.SAME_TIME_UNIT
                "ANY_TIMEFRAME" -> ChartSearchTimeframeMode.ANY_TIMEFRAME
                else -> throw invalidSearchPreference("Unsupported timeframeMode.", "timeframeMode", value)
            }
        }

        private fun symbolMode(value: String): ChartSearchSymbolMode {
            return when (normalize(value)) {
                "SAME_SYMBOL_ONLY" -> ChartSearchSymbolMode.SAME_SYMBOL_ONLY
                "ANY_SYMBOL" -> ChartSearchSymbolMode.ANY_SYMBOL
                else -> throw invalidSearchPreference("Unsupported symbolMode.", "symbolMode", value)
            }
        }

        private fun assetScope(value: String): ChartSearchAssetScope {
            return when (normalize(value)) {
                "SAME_ASSET_CLASS" -> ChartSearchAssetScope.SAME_ASSET_CLASS
                "ANY_ASSET_CLASS" -> ChartSearchAssetScope.ANY_ASSET_CLASS
                else -> throw invalidSearchPreference("Unsupported assetScope.", "assetScope", value)
            }
        }

        private fun instrumentTypeScope(value: String): ChartSearchInstrumentTypeScope {
            return when (normalize(value)) {
                "SAME_INSTRUMENT_TYPE" -> ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE
                "ANY" -> ChartSearchInstrumentTypeScope.ANY
                else -> throw invalidSearchPreference(
                    "Unsupported instrumentTypeScope.",
                    "instrumentTypeScope",
                    value
                )
            }
        }

        private fun value(contentJson: MutableMap<String, Any?>?, key: String?): Any? {
            return (if (contentJson == null) null else contentJson.get(key))
        }

        private fun mapValue(value: Any?, field: String): MutableMap<String, Any?> {
            if (value == null) return java.util.Map.of<String, Any?>()
            if (value is MutableMap<*, *>) {
                val result: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
                for (entry in value.entries) {
                    if (entry.key is String) result.put(entry.key as String, entry.value)
                }
                return result
            }
            throw invalidSearchPreference(field + " must be a JSON object.", field, value)
        }

        private fun productFormScope(value: String): ChartSearchProductFormScope {
            return when (normalize(value)) {
                "SAME_PRODUCT_FORM" -> ChartSearchProductFormScope.SAME_PRODUCT_FORM
                "ANY" -> ChartSearchProductFormScope.ANY
                else -> throw invalidSearchPreference(
                    "Unsupported productFormScope.",
                    "productFormScope",
                    value
                )
            }
        }

        private fun searchEngineVersion(value: Any?): String? {
            if (value == null) return null
            if (value !is String || value.isJavaBlank()) {
                throw invalidSearchPreference(
                    "searchEngineVersion must be a non-blank engine identifier.",
                    "searchEngineVersion",
                    value
                )
            }
            val normalized: String = value.trim { it <= ' ' }.lowercase()
            if (!normalized.matches("[a-z0-9][a-z0-9._-]{0,79}".toRegex())) {
                throw invalidSearchPreference(
                    "searchEngineVersion contains unsupported characters.",
                    "searchEngineVersion",
                    value
                )
            }
            return normalized
        }

        private fun stringValue(value: Any?, defaultValue: String?): String? {
            if (value == null) return defaultValue
            if (value is String && !value.isJavaBlank()) return value
            throw invalidSearchPreference("Search preference must be a string.", "searchPreferences", value)
        }

        private fun nullableIntValue(value: Any?, defaultValue: Int, field: String): Int {
            if (value == null) return defaultValue
            if (value is Number) return value.toInt()
            throw invalidSearchPreference(field + " must be a number or null.", field, value)
        }

        private fun intValue(value: Any?, defaultValue: Int, field: String): Int {
            val nullable: Int = nullableIntValue(value, defaultValue, field)
            if (nullable < 0) {
                throw invalidSearchPreference(field + " must be greater than or equal to zero.", field, value)
            }
            return nullable
        }

        private fun normalize(value: String): String {
            return value.trim { it <= ' ' }.uppercase()
        }

        private fun invalidSearchPreference(message: String?, field: String, value: Any?): ChatApiException {
            return ChatApiException(
                HttpStatus.BAD_REQUEST,
                "CHAT_SEARCH_INVALID_PREFERENCE",
                message,
                java.util.Map.of<String, Any?>("field", field, "value", value.toString())
            )
        }
    }
}
