package wcwdfu.weasel.community.service

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import wcwdfu.weasel.community.api.response.CommunityFieldError
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityReactionType

@Component
class CommunityContentValidator {
    fun category(value: String): CommunityCategory {
        try {
            return CommunityCategory.valueOf(value.trim { it <= ' ' }.uppercase())
        } catch (exception: Exception) {
            throw invalid("category", "카테고리는 notices, suggestions, free 중 하나여야 합니다.")
        }
    }

    fun reaction(value: String): CommunityReactionType {
        try {
            return CommunityReactionType.valueOf(value.trim { it <= ' ' }.uppercase())
        } catch (exception: Exception) {
            throw invalid("reaction", "반응은 like 또는 dislike여야 합니다.")
        }
    }

    fun comment(content: String?): String {
        val normalized = if (content == null) "" else content.trim { it <= ' ' }
        if (normalized.isEmpty() || normalized.length > 2000) throw invalid("content", "댓글은 1~2,000자여야 합니다.")
        return normalized
    }

    private fun invalid(field: String?, reason: String?): CommunityApiException {
        return CommunityApiException(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_REQUEST",
            "입력값을 확인해 주세요.",
            java.util.List.of<CommunityFieldError>(CommunityFieldError(field, reason))
        )
    }
}
