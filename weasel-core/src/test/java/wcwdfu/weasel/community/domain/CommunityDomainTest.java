package wcwdfu.weasel.community.domain;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.user.account.domain.UserAccount;

class CommunityDomainTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void reactionCountsStayConsistentAcrossCreateSwitchAndCancel() {
        CommunityPost post = post();

        post.changeReactionCounts(null, CommunityReactionType.LIKE);
        assertThat(post.getLikeCount()).isEqualTo(1);
        assertThat(post.getDislikeCount()).isZero();

        post.changeReactionCounts(CommunityReactionType.LIKE, CommunityReactionType.DISLIKE);
        assertThat(post.getLikeCount()).isZero();
        assertThat(post.getDislikeCount()).isEqualTo(1);

        post.changeReactionCounts(CommunityReactionType.DISLIKE, null);
        post.changeReactionCounts(CommunityReactionType.DISLIKE, null);
        assertThat(post.getLikeCount()).isZero();
        assertThat(post.getDislikeCount()).isZero();
    }

    @Test
    void deletedCommentRetainsTreeDataButRemovesContent() {
        CommunityPost post = post();
        CommunityComment root = new CommunityComment(post, null, user(), (short) 0, "content");

        root.delete();

        assertThat(root.isDeleted()).isTrue();
        assertThat(root.getContent()).isNull();
        assertThat(root.getDepth()).isZero();
        assertThat(root.getParentComment()).isNull();
    }

    @Test
    void editingCommentContentRecordsEditedAt() {
        CommunityPost post = post();
        CommunityComment comment = new CommunityComment(post, null, user(), (short) 0, "before");

        assertThat(comment.getEditedAt()).isNull();

        comment.updateContent("after");

        assertThat(comment.getContent()).isEqualTo("after");
        assertThat(comment.getEditedAt()).isNotNull();
    }

    private UserAccount user() {
        return new UserAccount("sub", "user@example.com", true, "user", "User", null, Instant.now());
    }

    private CommunityPost post() {
        return new CommunityPost(
            CommunityCategory.FREE,
            user(),
            "title",
            objectMapper.createObjectNode().put("type", "doc").set(
                "content",
                objectMapper.createArrayNode()
            ),
            "content",
            1
        );
    }
}
