package wcwdfu.weasel.community.service

import java.util.UUID

import jakarta.validation.constraints.NotNull
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostAttachment
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import java.time.Instant
import java.util.*
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future

@Tag("medium")
@SpringBootTest
class CommunityAttachmentConcurrencyIntegrationTest @Autowired constructor(
    private val communityService: CommunityService,
    private val postRepository: CommunityPostRepository,
    private val attachmentRepository: CommunityPostAttachmentRepository,
    private val userRepository: UserAccountRepository,
    private val objectMapper: ObjectMapper
) {
    @Test
    @kotlin.Throws(Exception::class)
    fun sameAttachmentCanBeClaimedByOnlyOneConcurrentPostCreation() {
        val suffix = UUID.randomUUID().toString()
        val user: UserAccount = userRepository.saveAndFlush<UserAccount>(
            wcwdfu.weasel.user.account.domain.UserAccount(
                "attachment-race-" + suffix,
                "attachment-race-" + suffix + "@example.com",
                true,
                "ar-" + suffix.substring(0, 12),
                "Attachment Race",
                null,
                Instant.now()
            )
        )
        val attachmentId = UUID.randomUUID()
        val titlePrefix = "attachment-race-post-" + suffix + "-"
        attachmentRepository.saveAndFlush<CommunityPostAttachment>(
            CommunityPostAttachment(
                attachmentId,
                user,
                "LOCAL",
                "community-attachments/test/" + attachmentId + ".png",
                "test.png",
                "image/png",
                1024L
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
            val results: MutableList<String>?
            Executors.newFixedThreadPool(2).use { executor ->
                val first: Future<String?> = executor.submit<String?>(Callable {
                    createPost(
                        principal, attachmentId, titlePrefix + "first", ready, start
                    )
                })
                val second: Future<String?> = executor.submit<String?>(Callable {
                    createPost(
                        principal, attachmentId, titlePrefix + "second", ready, start
                    )
                })
                ready.await()
                start.countDown()
                results = java.util.List.of<String>(first.get(), second.get())
            }
            Assertions.assertThat<String?>(results).containsExactlyInAnyOrder("CREATED", "COMMUNITY_ATTACHMENT_IN_USE")
            val attached = attachmentRepository.findWithRelationsById(attachmentId).orElseThrow()
            Assertions.assertThat<CommunityPost?>(attached.post).isNotNull()
            Assertions.assertThat<CommunityPost?>(postsWithTitlePrefix(titlePrefix)).hasSize(1)
        } finally {
            attachmentRepository.deleteById(attachmentId)
            postRepository.deleteAll(postsWithTitlePrefix(titlePrefix))
            userRepository.deleteById(user.id!!)
        }
    }

    private fun createPost(
        principal: OAuth2User?,
        attachmentId: UUID,
        title: String?,
        ready: CountDownLatch,
        start: CountDownLatch
    ): String? {
        try {
            ready.countDown()
            start.await()
            communityService.createPost(
                principal, CreateCommunityPostRequest(
                    "free",
                    title,
                    objectMapper.readTree("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"content\"}]}]}"),
                    1,
                    null,
                    java.util.List.of<@NotNull UUID>(attachmentId)
                )
            )
            return "CREATED"
        } catch (exception: CommunityApiException) {
            return exception.code
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException(exception)
        } catch (exception: Exception) {
            throw IllegalStateException(exception)
        }
    }

    private fun postsWithTitlePrefix(titlePrefix: String?): MutableList<CommunityPost> {
        return postRepository.findAll().stream()
            .filter { post: CommunityPost -> post.title != null && post.title!!.startsWith(titlePrefix!!) }
            .toList()
    }
}
