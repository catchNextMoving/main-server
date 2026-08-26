package wcwdfu.weasel.community.api.response;

import java.util.List;

public record CommunityCommentListResponse(
    List<CommunityCommentResponse> items,
    int page,
    int pageSize,
    long totalItems,
    int totalPages
) {
}
