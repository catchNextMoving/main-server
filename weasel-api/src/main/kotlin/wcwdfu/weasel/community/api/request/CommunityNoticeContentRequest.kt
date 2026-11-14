package wcwdfu.weasel.community.api.request

import jakarta.validation.constraints.Size
import tools.jackson.databind.JsonNode

@kotlin.jvm.JvmRecord
data class CommunityNoticeContentRequest(
    @field:Size(max = 160) val title: @Size(max = 160) String?,
    val contentDocument: JsonNode?,
    val contentSchemaVersion: Int?
)
