package wcwdfu.weasel.community.api.response;

import java.time.Instant;
import java.util.Map;

public record CommunityPostSummaryResponse(
    String id,
    String category,
    CommunityAuthorResponse author,
    String title,
    String contentText,
    Map<String, CommunityNoticeSummaryResponse> noticeContents,
    Instant createdAt,
    Instant updatedAt,
    long viewCount,
    long commentCount,
    long imageAttachmentCount,
    long likeCount,
    long dislikeCount,
    String myReaction,
    boolean isBookmarked,
    boolean isAuthor,
    boolean isPinned,
    boolean isDeleted
) {
}
