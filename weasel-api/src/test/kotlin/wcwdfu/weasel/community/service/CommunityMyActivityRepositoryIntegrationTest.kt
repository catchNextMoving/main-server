package wcwdfu.weasel.community.service

import java.util.UUID
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityCommentReaction
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostBookmark
import wcwdfu.weasel.community.domain.CommunityPostReaction
import wcwdfu.weasel.community.domain.CommunityReactionType
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository
import wcwdfu.weasel.community.infra.CommunityCommentRepository
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.PageRequest
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.community.domain.*
import wcwdfu.weasel.community.infra.*
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import java.time.Instant
import java.util.*

@Tag("medium")
@SpringBootTest
@Transactional
class CommunityMyActivityRepositoryIntegrationTest {
    @Autowired
    private lateinit var userRepository: UserAccountRepository

    @Autowired
    private lateinit var postRepository: CommunityPostRepository

    @Autowired
    private lateinit var commentRepository: CommunityCommentRepository

    @Autowired
    private lateinit var postReactionRepository: CommunityPostReactionRepository

    @Autowired
    private lateinit var commentReactionRepository: CommunityCommentReactionRepository

    @Autowired
    private lateinit var bookmarkRepository: CommunityPostBookmarkRepository

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    @Test
    @kotlin.Throws(Exception::class)
    fun myActivityQueriesKeepDeletedPostsAndCommentsWithDeletionState() {
        val suffix = UUID.randomUUID().toString()
        val user: UserAccount = userRepository.saveAndFlush<UserAccount>(
            wcwdfu.weasel.user.account.domain.UserAccount(
                "my-activity-" + suffix,
                "my-activity-" + suffix + "@example.com",
                true,
                "activity-" + suffix.substring(0, 6),
                "Activity User",
                null,
                Instant.now()
            )
        )
        val post: CommunityPost = postRepository.saveAndFlush<CommunityPost>(
            wcwdfu.weasel.community.domain.CommunityPost(
                wcwdfu.weasel.community.domain.CommunityCategory.FREE,
                user,
                "deleted post",
                objectMapper.readTree("{\"type\":\"doc\",\"content\":[]}"),
                "deleted post content",
                1
            )
        )
        val comment: CommunityComment = commentRepository.saveAndFlush<CommunityComment>(
            wcwdfu.weasel.community.domain.CommunityComment(
                post, null, user, 0.toShort(), "deleted comment"
            )
        )
        postReactionRepository.saveAndFlush<CommunityPostReaction>(
            CommunityPostReaction(
                post,
                user,
                CommunityReactionType.LIKE
            )
        )
        commentReactionRepository.saveAndFlush<CommunityCommentReaction>(
            CommunityCommentReaction(
                comment, user, CommunityReactionType.LIKE
            )
        )
        bookmarkRepository.saveAndFlush<CommunityPostBookmark>(CommunityPostBookmark(post, user))
        comment.delete()
        post.delete()
        commentRepository.flush()
        postRepository.flush()
        val page = PageRequest.of(0, 20)

        val authoredPost: CommunityPostSummaryProjection =
            postRepository.findAuthoredSummaries(user.id, page).getContent().first()
        val likedPost: CommunityPostSummaryProjection = postRepository.findReactedSummaries(
            user.id, CommunityReactionType.LIKE, page
        ).getContent().first()
        val bookmarkedPost: CommunityPostSummaryProjection =
            postRepository.findBookmarkedSummaries(user.id, page).getContent().first()
        val authoredComment: CommunityComment =
            commentRepository.findAuthoredComments(user.id, page).getContent().first()
        val likedComment: CommunityComment = commentRepository.findReactedComments(
            user.id, CommunityReactionType.LIKE, page
        ).getContent().first()

        Assertions.assertThat(authoredPost.deletedAt).isNotNull()
        Assertions.assertThat(likedPost.id).isEqualTo(post.id)
        Assertions.assertThat(bookmarkedPost.id).isEqualTo(post.id)
        Assertions.assertThat(authoredComment.deleted).isTrue()
        Assertions.assertThat(authoredComment.post!!.deleted).isTrue()
        Assertions.assertThat(likedComment.id).isEqualTo(comment.id)
    }
}
