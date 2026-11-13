package wcwdfu.weasel.search.api.response

@kotlin.jvm.JvmRecord
data class ChartSearchStreamSnapshot(
    val threadId: Long?,
    val serverTime: Long,
    val requests: MutableList<ChartSearchStatusResponse>?
)
