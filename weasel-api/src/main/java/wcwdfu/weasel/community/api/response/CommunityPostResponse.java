package wcwdfu.weasel.community.api.response;

import tools.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record CommunityPostResponse(
    String id,
    String category,
    CommunityAuthorResponse author,
    String title,
    JsonNode contentDocument,
    String contentText,
    Integer contentSchemaVersion,
    Map<String, CommunityNoticeContentResponse> noticeContents,
    Instant createdAt,
    Instant updatedAt,
    long viewCount,
    long commentCount,
    long likeCount,
    long dislikeCount,
    String myReaction,
    boolean isBookmarked,
    boolean isAuthor,
    boolean isPinned,
    List<CommunityImageAttachmentResponse> imageAttachments
) {
}
