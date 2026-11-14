package wcwdfu.weasel.search.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest

object ChartSearchScopeMetadataValidator {
    fun missingRequiredMetadata(
        request: SearchEngineSearchRequest,
        inputPattern: ChartSearchInputPattern
    ): MutableList<String>? {
        val filters = request.searchOptions!!.filters
        val sourceChart = inputPattern.sourceChart
        val missingFields: MutableList<String> = ArrayList<String>()
        addIfRequiredAndMissing(
            missingFields,
            "SAME_ASSET_CLASS" == filters!!.assetScope,
            "asset_class",
            firstNonBlank(inputPattern.assetClass, if (sourceChart == null) null else sourceChart.assetClass)
        )
        addIfRequiredAndMissing(
            missingFields,
            "SAME_INSTRUMENT_TYPE" == filters.instrumentTypeScope,
            "instrument_type",
            firstNonBlank(
                inputPattern.instrumentType,
                if (sourceChart == null) null else sourceChart.instrumentType
            )
        )
        addIfRequiredAndMissing(
            missingFields,
            "SAME_PRODUCT_FORM" == filters.productFormScope,
            "product_form",
            firstNonBlank(inputPattern.productForm, if (sourceChart == null) null else sourceChart.productForm)
        )
        return java.util.List.copyOf<String>(missingFields)
    }

    private fun addIfRequiredAndMissing(
        missingFields: MutableList<String>,
        required: Boolean,
        field: String?,
        value: String?
    ) {
        if (required && value == null) missingFields.add(field!!)
    }

    private fun firstNonBlank(primary: String?, fallback: String?): String? {
        if (primary != null && !primary.isJavaBlank()) return primary
        return if (fallback == null || fallback.isJavaBlank()) null else fallback
    }
}
