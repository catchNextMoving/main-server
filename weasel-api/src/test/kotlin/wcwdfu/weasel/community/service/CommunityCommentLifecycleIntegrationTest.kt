package wcwdfu.weasel.community.service

import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.infra.CommunityCommentRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@Tag("medium")
@SpringBootTest
@Transactional
class CommunityCommentLifecycleIntegrationTest @Autowired constructor(
    private val commentService: CommunityCommentService,
    private val postRepository: CommunityPostRepository,
    private val commentRepository: CommunityCommentRepository,
    private val userRepository: UserAccountRepository,
    private val entityManager: EntityManager,
    private val jdbc: JdbcTemplate,
    transactionManager: PlatformTransactionManager
) {
    private val transaction = TransactionTemplate(transactionManager)

    @Test
    fun ownerCanUpdateCommentOnActivePost() {
        val fixture = fixture()

        commentService.updateComment(fixture.principal, fixture.comment.id, "updated content")
        entityManager.flush()
        entityManager.clear()

        val saved = commentRepository.findById(fixture.comment.id!!).orElseThrow()
        assertThat(saved.content).isEqualTo("updated content")
        assertThat(saved.editedAt).isNotNull()
    }

    @Test
    fun ownerCannotUpdateCommentAfterParentPostIsDeleted() {
        val fixture = fixture()
        fixture.post.delete()
        entityManager.flush()
        entityManager.clear()

        val exception = assertThrows(CommunityApiException::class.java) {
            commentService.updateComment(fixture.principal, fixture.comment.id, "must not be saved")
        }

        assertThat(exception.status).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat(exception.code).isEqualTo("COMMUNITY_POST_NOT_FOUND")
        entityManager.clear()
        val saved = commentRepository.findById(fixture.comment.id!!).orElseThrow()
        assertThat(saved.content).isEqualTo("original content")
        assertThat(saved.editedAt).isNull()
    }

    @Test
    fun deletedCommentOnActivePostStillReturnsConflict() {
        val fixture = fixture()
        fixture.comment.delete()
        entityManager.flush()
        entityManager.clear()

        val exception = assertThrows(CommunityApiException::class.java) {
            commentService.updateComment(fixture.principal, fixture.comment.id, "must not be restored")
        }

        assertThat(exception.status).isEqualTo(HttpStatus.CONFLICT)
        assertThat(exception.code).isEqualTo("COMMUNITY_COMMENT_DELETED")
        entityManager.clear()
        assertThat(commentRepository.findById(fixture.comment.id!!).orElseThrow().content).isNull()
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun waitingMutationObservesConcurrentCommentDeletion(deleteAgain: Boolean) {
        val fixture = requireNotNull(transaction.execute { fixture() })
        val backendIds = LinkedBlockingQueue<Int>()
        try {
            Executors.newSingleThreadExecutor().use { executor ->
                lateinit var waiting: Future<String>
                transaction.executeWithoutResult {
                    postRepository.findActiveByIdForUpdate(fixture.post.id).orElseThrow()
                    waiting = executor.submit(Callable {
                        try {
                            transaction.execute {
                                backendIds.put(requireNotNull(jdbc.queryForObject("select pg_backend_pid()", Int::class.java)))
                                if (deleteAgain) commentService.deleteComment(fixture.principal, fixture.comment.id)
                                else commentService.updateComment(fixture.principal, fixture.comment.id, "must not be restored")
                            }
                            "OK"
                        } catch (exception: CommunityApiException) { requireNotNull(exception.code) }
                    })
                    val backendId = requireNotNull(backendIds.poll(10, TimeUnit.SECONDS))
                    awaitPostLock(backendId)
                    commentService.deleteComment(fixture.principal, fixture.comment.id)
                }
                assertThat(waiting.get(20, TimeUnit.SECONDS))
                    .isEqualTo(if (deleteAgain) "OK" else "COMMUNITY_COMMENT_DELETED")
            }
            assertThat(jdbc.queryForObject("select is_deleted from community_comment where id = ?", Boolean::class.java, fixture.comment.id)).isTrue()
            assertThat(jdbc.queryForObject("select content from community_comment where id = ?", String::class.java, fixture.comment.id)).isNull()
            assertThat(jdbc.queryForObject("select comment_count from community_post where id = ?", Long::class.java, fixture.post.id)).isZero()
        } finally {
            commentRepository.deleteById(fixture.comment.id!!)
            postRepository.deleteById(fixture.post.id!!)
            userRepository.deleteById(fixture.post.author!!.id!!)
        }
    }

    private fun awaitPostLock(backendId: Int) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var blocked = false
        while (System.nanoTime() < deadline) {
            blocked = jdbc.queryForObject("select cardinality(pg_blocking_pids(?)) > 0", Boolean::class.java, backendId) == true
            if (blocked) break
            Thread.sleep(20)
        }
        assertThat(blocked).describedAs("The mutation must wait for the parent post lock before deletion commits").isTrue()
    }

    private fun fixture(): Fixture {
        val suffix = UUID.randomUUID().toString()
        val user = userRepository.saveAndFlush(
            UserAccount(
                "comment-lifecycle-$suffix", "comment-lifecycle-$suffix@example.com", true,
                "cl-${suffix.take(12)}", "Comment Lifecycle", null, Instant.now()
            )
        )
        val post = postRepository.saveAndFlush(
            CommunityPost(
                CommunityCategory.FREE, user, "comment lifecycle",
                ObjectMapper().readTree("""{"type":"doc","content":[]}"""), "content", 1
            )
        )
        post.incrementCommentCount()
        val comment = commentRepository.saveAndFlush(CommunityComment(post, null, user, 0, "original content"))
        val principal = DefaultOAuth2User(
            listOf(SimpleGrantedAuthority("ROLE_USER")), mapOf("sub" to requireNotNull(user.googleSub)), "sub"
        )
        return Fixture(post, comment, principal)
    }

    private data class Fixture(val post: CommunityPost, val comment: CommunityComment, val principal: OAuth2User)
}
