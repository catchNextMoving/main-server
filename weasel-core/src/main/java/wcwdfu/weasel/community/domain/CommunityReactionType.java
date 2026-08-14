package wcwdfu.weasel.community.domain;

import java.util.Locale;

public enum CommunityReactionType {
    LIKE,
    DISLIKE;

    public String apiValue() {
        return name().toLowerCase(Locale.ROOT);
    }
}
