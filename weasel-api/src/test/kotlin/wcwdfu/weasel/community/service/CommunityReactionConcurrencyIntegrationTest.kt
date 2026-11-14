package wcwdfu.weasel.community.service

import tools.jackson.databind.ObjectMapper
import java.util.UUID
import wcwdfu.weasel.community.domain.CommunityCategory

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostReaction
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import java.time.Instant
import java.util.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future

@Tag("medium")
@SpringBootTest
class CommunityReactionConcurrencyIntegrationTest @Autowired constructor(
    private val communityService: CommunityService,
    private val postRepository: CommunityPostRepository,
    private val reactionRepository: CommunityPostReactionRepository,
    private val userRepository: UserAccountRepository
) {
    @Test
    @kotlin.Throws(Exception::class)
    fun concurrentSameReactionIsSerializedWithoutDuplicateCount() {
        val suffix = UUID.randomUUID().toString()
        val user: UserAccount = userRepository.saveAndFlush<UserAccount>(
            wcwdfu.weasel.user.account.domain.UserAccount(
                "community-test-" + suffix,
                "community-test-" + suffix + "@example.com",
                true,
                "cr-" + suffix.substring(0, 12),
                "Community Test",
                null,
                Instant.now()
            )
        )
        val post: CommunityPost = postRepository.saveAndFlush<CommunityPost>(
            wcwdfu.weasel.community.domain.CommunityPost(
                wcwdfu.weasel.community.domain.CommunityCategory.FREE,
                user,
                "title",
                tools.jackson.databind.ObjectMapper()
                    .readTree("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"content\"}]}]}"),
                "content",
                1
            )
        )
        val principal: OAuth2User = DefaultOAuth2User(
            java.util.List.of<SimpleGrantedAuthority>(SimpleGrantedAuthority("ROLE_USER")),
            java.util.Map.of<String, Any?>("sub", user.googleSub),
            "sub"
        )

        try {
            val ready = CountDownLatch(2)
            val start = CountDownLatch(1)
            Executors.newFixedThreadPool(2).use { executor ->
                val first: Future<*> = executor.submit(Runnable { react(principal, post.id, ready, start) })
                val second: Future<*> = executor.submit(Runnable { react(principal, post.id, ready, start) })
                ready.await()
                start.countDown()
                first.get()
                second.get()
            }
            val result = postRepository.findById(post.id!!).orElseThrow()
            Assertions.assertThat(result.contentDocument!!.path("type").asText()).isEqualTo("doc")
            Assertions.assertThat(result.contentText).isEqualTo("content")
            Assertions.assertThat(result.contentSchemaVersion).isEqualTo(1)
            Assertions.assertThat(result.likeCount).isZero()
            Assertions.assertThat(result.dislikeCount).isZero()
            Assertions.assertThat<CommunityPostReaction?>(
                reactionRepository.findAllByPostIdInAndUserId(
                    java.util.List.of<Long>(
                        post.id
                    ), user.id
                )
            ).isEmpty()
        } finally {
            reactionRepository.deleteAll(
                reactionRepository.findAllByPostIdInAndUserId(java.util.List.of<Long>(post.id), user.id)
            )
            postRepository.deleteById(post.id!!)
            userRepository.deleteById(user.id!!)
        }
    }

    private fun react(
        principal: OAuth2User?,
        postId: Long?,
        ready: CountDownLatch,
        start: CountDownLatch
    ) {
        try {
            ready.countDown()
            start.await()
            communityService.reactToPost(principal, postId, "like")
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException(exception)
        }
    }
}
