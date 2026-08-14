package wcwdfu.weasel.community.service;

import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.community.api.response.CommunityFieldError;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityReactionType;

@Component
public class CommunityContentValidator {

    public CommunityCategory category(String value) {
        try {
            return CommunityCategory.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (Exception exception) {
            throw invalid("category", "카테고리는 notices, suggestions, free 중 하나여야 합니다.");
        }
    }

    public CommunityReactionType reaction(String value) {
        try {
            return CommunityReactionType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (Exception exception) {
            throw invalid("reaction", "반응은 like 또는 dislike여야 합니다.");
        }
    }

    public String comment(String content) {
        String normalized = content == null ? "" : content.trim();
        if (normalized.isEmpty() || normalized.length() > 2_000) {
            throw invalid("content", "댓글은 1~2,000자여야 합니다.");
        }
        return normalized;
    }

    private CommunityApiException invalid(String field, String reason) {
        return new CommunityApiException(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_REQUEST",
            "입력값을 확인해 주세요.",
            List.of(new CommunityFieldError(field, reason))
        );
    }
}
