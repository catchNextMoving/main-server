package wcwdfu.weasel.search.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.search.infra.SearchEngineSearchResponse

object ChartSearchClarificationContract {
    const val SEARCH_NEEDS_INPUT: String = "SEARCH_NEEDS_INPUT"
    const val MISSING_CHART_METADATA: String = "missing_chart_metadata"
    const val IMAGE_REPLACEMENT_REQUIRED: String = "image_replacement_required"

    private val LEGACY_MISSING_METADATA_WARNING_CODES: MutableSet<String> = mutableSetOf<String>(
        "missing_symbol",
        "missing_interval",
        "missing_timeframe",
        "missing_asset_class",
        "missing_instrument_type",
        "missing_product_form",
        "missing_date_range",
        "missing_image"
    )

    fun normalizeMissingFields(missingFields: MutableList<String>?): MutableList<String>? {
        if (missingFields == null || missingFields.isEmpty()) return mutableListOf<String>()

        val normalized: MutableSet<String> = LinkedHashSet<String>()
        for (missingField in missingFields) normalized.add(normalizeMissingField(missingField))
        return java.util.List.copyOf<String>(normalized)
    }

    fun warningCodes(
        warnings: List<SearchEngineSearchResponse.Warning?>?,
        requiredCode: String?
    ): MutableList<MutableMap<String, Any?>>? {
        val codes: MutableSet<String> = LinkedHashSet<String>()
        if (warnings != null) {
            for (warning in warnings) {
                if (warning == null) continue
                val code = normalizeBlankToNull(warning.code)
                if (code != null) codes.add(normalizeWarningCode(code, requiredCode)!!)
            }
        }
        if (requiredCode != null) codes.add(requiredCode)

        val values: MutableList<MutableMap<String, Any?>> = ArrayList<MutableMap<String, Any?>>(codes.size)
        for (code in codes) {
            val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
            value.put("code", code)
            values.add(value)
        }
        return java.util.List.copyOf<MutableMap<String, Any?>?>(values)
    }

    private fun normalizeWarningCode(code: String?, requiredCode: String?): String? {
        if (MISSING_CHART_METADATA == requiredCode
            && LEGACY_MISSING_METADATA_WARNING_CODES.contains(code)
        ) return MISSING_CHART_METADATA
        return code
    }

    private fun normalizeMissingField(missingField: String?): String {
        val value = normalizeBlankToNull(missingField)
        checkNotNull(value) { "Search clarification field must not be blank." }

        return when (value) {
            "symbol" -> "symbol"
            "interval", "timeframe" -> "timeframe"
            "asset_class", "assetClass" -> "asset_class"
            "instrument_type", "instrumentType" -> "instrument_type"
            "product_form", "productForm" -> "product_form"
            "image", "date_range", "dateRange" -> "image"
            else -> throw IllegalStateException(
                "Unsupported search clarification field: " + value
            )
        }
    }

    private fun normalizeBlankToNull(value: String?): String? {
        return (if (value == null || value.isJavaBlank()) null else value.trim { it <= ' ' })
    }
}
