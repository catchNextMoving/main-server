package wcwdfu.weasel.community.api.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

@kotlin.jvm.JvmRecord
data class CreateCommunityCommentRequest(
    @field:NotBlank @field:Size(max = 2_000) val content: @NotBlank @Size(max = 2000) String?,
    val parentCommentId: Long?
)
