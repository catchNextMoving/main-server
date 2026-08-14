package wcwdfu.weasel.community.domain;

import java.util.Locale;

public enum CommunityCategory {
    NOTICES(10),
    SUGGESTIONS(15),
    FREE(15);

    private final int defaultPageSize;

    CommunityCategory(int defaultPageSize) {
        this.defaultPageSize = defaultPageSize;
    }

    public int defaultPageSize() {
        return defaultPageSize;
    }

    public String apiValue() {
        return name().toLowerCase(Locale.ROOT);
    }
}
