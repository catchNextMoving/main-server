package wcwdfu.weasel.community.api.request

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import tools.jackson.databind.JsonNode
import java.util.UUID

@kotlin.jvm.JvmRecord
data class CreateCommunityPostRequest(
    @field:NotBlank val category: @NotBlank String?,
    @field:Size(max = 160) val title: @Size(max = 160) String?,
    val contentDocument: JsonNode?,
    val contentSchemaVersion: Int?,
    val noticeContents: MutableMap<@NotBlank String, @NotNull @Valid CommunityNoticeContentRequest>?,
    @field:NotNull @field:Size(max = 5) val attachmentIds: @NotNull @Size(max = 5) MutableList<@NotNull UUID>?
)
