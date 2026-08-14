package wcwdfu.weasel.community.api.request;

import jakarta.validation.constraints.NotNull;

public record CommunityPinRequest(@NotNull Boolean isPinned) {
}
