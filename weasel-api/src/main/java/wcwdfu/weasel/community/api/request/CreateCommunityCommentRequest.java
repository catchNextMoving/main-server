package wcwdfu.weasel.community.api.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateCommunityCommentRequest(
    @NotBlank @Size(max = 2_000) String content,
    Long parentCommentId
) {
}
