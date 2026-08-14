package wcwdfu.weasel.community.api.request;

import jakarta.validation.constraints.NotBlank;

public record CommunityReactionRequest(@NotBlank String reaction) {
}
