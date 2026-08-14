package wcwdfu.weasel.community.api.request;

import tools.jackson.databind.JsonNode;
import jakarta.validation.constraints.Size;

public record CommunityNoticeContentRequest(
    @Size(max = 160) String title,
    JsonNode contentDocument,
    Integer contentSchemaVersion
) {
}
