package wcwdfu.weasel.community.api.response;

import java.util.List;

public record CommunityPostListResponse(
    List<CommunityPostSummaryResponse> items,
    int page,
    int pageSize,
    long totalItems,
    int totalPages
) {
}
