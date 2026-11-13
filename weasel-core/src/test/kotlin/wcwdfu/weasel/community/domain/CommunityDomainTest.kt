package wcwdfu.weasel.community.domain

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

class CommunityDomainTest {
    private val objectMapper = ObjectMapper()

    @Test
    fun reactionCountsStayConsistentAcrossCreateSwitchAndCancel() {
        val post = post()

        post.changeReactionCounts(null, CommunityReactionType.LIKE)
        Assertions.assertThat(post.likeCount).isEqualTo(1)
        Assertions.assertThat(post.dislikeCount).isZero()

        post.changeReactionCounts(CommunityReactionType.LIKE, CommunityReactionType.DISLIKE)
        Assertions.assertThat(post.likeCount).isZero()
        Assertions.assertThat(post.dislikeCount).isEqualTo(1)

        post.changeReactionCounts(CommunityReactionType.DISLIKE, null)
        post.changeReactionCounts(CommunityReactionType.DISLIKE, null)
        Assertions.assertThat(post.likeCount).isZero()
        Assertions.assertThat(post.dislikeCount).isZero()
    }

    @Test
    fun deletedCommentRetainsTreeDataButRemovesContent() {
        val post = post()
        val root = CommunityComment(post, null, user(), 0.toShort(), "content")

        root.delete()

        Assertions.assertThat(root.deleted).isTrue()
        Assertions.assertThat(root.content).isNull()
        Assertions.assertThat(root.depth).isZero()
        Assertions.assertThat<CommunityComment?>(root.parentComment).isNull()
    }

    @Test
    fun editingCommentContentRecordsEditedAt() {
        val post = post()
        val comment = CommunityComment(post, null, user(), 0.toShort(), "before")

        Assertions.assertThat(comment.editedAt).isNull()

        comment.updateContent("after")

        Assertions.assertThat(comment.content).isEqualTo("after")
        Assertions.assertThat(comment.editedAt).isNotNull()
    }

    private fun user(): UserAccount {
        return UserAccount("sub", "user@example.com", true, "user", "User", null, Instant.now())
    }

    private fun post(): CommunityPost {
        return CommunityPost(
            CommunityCategory.FREE,
            user(),
            "title",
            objectMapper.createObjectNode().put("type", "doc").set(
                "content",
                objectMapper.createArrayNode()
            ),
            "content",
            1
        )
    }
}
