package wcwdfu.weasel.community.api.response;

import tools.jackson.databind.JsonNode;

public record CommunityNoticeContentResponse(
    String title,
    JsonNode contentDocument,
    String contentText,
    int contentSchemaVersion
) {
}
