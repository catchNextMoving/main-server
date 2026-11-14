package wcwdfu.weasel.community.api.request

import jakarta.validation.constraints.NotNull

@kotlin.jvm.JvmRecord
data class CommunityPinRequest(@field:NotNull val isPinned: @NotNull Boolean?)
