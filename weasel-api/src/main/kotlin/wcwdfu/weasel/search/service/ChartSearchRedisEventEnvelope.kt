package wcwdfu.weasel.search.service

import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent

@kotlin.jvm.JvmRecord
data class ChartSearchRedisEventEnvelope(
    val userId: Long?,
    val threadId: Long?,
    val event: ChartSearchStreamEvent?
)
