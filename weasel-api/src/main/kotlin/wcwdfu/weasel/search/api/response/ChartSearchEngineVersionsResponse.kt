package wcwdfu.weasel.search.api.response

@kotlin.jvm.JvmRecord
data class ChartSearchEngineVersionsResponse(
    val defaultVersion: String?,
    val versions: MutableList<EngineVersion>?
) {
    @kotlin.jvm.JvmRecord
    data class EngineVersion(
        val version: String?,
        val displayName: String?,
        val selectable: Boolean
    )
}
