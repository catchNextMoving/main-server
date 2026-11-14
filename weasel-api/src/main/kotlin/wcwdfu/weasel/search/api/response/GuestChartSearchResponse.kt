package wcwdfu.weasel.search.api.response

import wcwdfu.weasel.search.domain.ChartSearchInputPattern

@kotlin.jvm.JvmRecord
data class GuestChartSearchResponse(
    val requestId: String?,
    val status: String?,
    val inputPattern: ChartSearchInputPattern?,
    val resultSet: MutableMap<String, Any?>?,
    val errorCode: String?,
    val missingFields: MutableList<String>?,
    val warnings: MutableList<MutableMap<String, Any?>>?
)
