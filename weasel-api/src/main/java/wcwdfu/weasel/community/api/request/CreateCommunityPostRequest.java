package wcwdfu.weasel.community.api.request;

import tools.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record CreateCommunityPostRequest(
    @NotBlank String category,
    @Size(max = 160) String title,
    JsonNode contentDocument,
    Integer contentSchemaVersion,
    Map<@NotBlank String, @NotNull @Valid CommunityNoticeContentRequest> noticeContents,
    @NotNull @Size(max = 5) List<@NotNull UUID> attachmentIds
) {
}
