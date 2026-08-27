package wcwdfu.weasel.community.infra;

import java.time.Instant;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.domain.UserStatus;

public interface CommunityPostSummaryProjection {
    Long getId();
    CommunityCategory getCategory();
    AuthorProjection getAuthor();
    String getTitle();
    String getContentText();
    boolean getPinned();
    long getViewCount();
    long getCommentCount();
    long getLikeCount();
    long getDislikeCount();
    Instant getCreatedAt();
    Instant getUpdatedAt();
    Instant getDeletedAt();

    interface AuthorProjection {
        Long getId();
        String getNickname();
        UserStatus getStatus();
        UserRole getRole();
    }
}
