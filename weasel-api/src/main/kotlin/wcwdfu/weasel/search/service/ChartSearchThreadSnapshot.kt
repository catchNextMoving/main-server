package wcwdfu.weasel.search.service

import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse

@kotlin.jvm.JvmRecord
data class ChartSearchThreadSnapshot(
    val userId: Long?,
    val requests: MutableList<ChartSearchStatusResponse>?
)
