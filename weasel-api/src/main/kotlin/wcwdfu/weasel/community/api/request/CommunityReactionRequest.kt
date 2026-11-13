package wcwdfu.weasel.community.api.request

import jakarta.validation.constraints.NotBlank

@kotlin.jvm.JvmRecord
data class CommunityReactionRequest(@field:NotBlank val reaction: @NotBlank String?)
