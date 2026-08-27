package wcwdfu.weasel.community.api.response;

import java.time.Instant;

public record CommunityCommentResponse(
    String id,
    String postId,
    String postCategory,
    String parentCommentId,
    int depth,
    CommunityAuthorResponse author,
    String content,
    Instant createdAt,
    Instant editedAt,
    long likeCount,
    long dislikeCount,
    String myReaction,
    boolean isAuthor,
    boolean isDeleted,
    boolean isPostDeleted
) {
}
