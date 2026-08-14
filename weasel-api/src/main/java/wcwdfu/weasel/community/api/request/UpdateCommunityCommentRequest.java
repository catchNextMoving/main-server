package wcwdfu.weasel.community.api.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateCommunityCommentRequest(@NotBlank @Size(max = 2_000) String content) {
}
