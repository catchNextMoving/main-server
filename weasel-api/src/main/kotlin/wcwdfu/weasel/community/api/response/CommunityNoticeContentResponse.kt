package wcwdfu.weasel.community.api.response

import tools.jackson.databind.JsonNode

@kotlin.jvm.JvmRecord
data class CommunityNoticeContentResponse(
    val title: String?,
    val contentDocument: JsonNode?,
    val contentText: String?,
    val contentSchemaVersion: Int
)
