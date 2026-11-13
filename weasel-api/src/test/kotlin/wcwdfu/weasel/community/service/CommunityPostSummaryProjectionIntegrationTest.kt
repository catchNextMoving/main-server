package wcwdfu.weasel.community.service

import java.util.UUID

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.PageRequest
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.infra.CommunityPostRepository
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import java.time.Instant
import java.util.*

@Tag("medium")
@SpringBootTest
@Transactional
class CommunityPostSummaryProjectionIntegrationTest @Autowired constructor(
    private val postRepository: CommunityPostRepository,
    private val userRepository: UserAccountRepository,
    private val objectMapper: ObjectMapper
) {
    @Test
    @kotlin.Throws(Exception::class)
    fun listProjectionLoadsPreviewWithoutMaterializingDetailDto() {
        val suffix = UUID.randomUUID().toString()
        val author: UserAccount = userRepository.saveAndFlush<UserAccount>(
            wcwdfu.weasel.user.account.domain.UserAccount(
                "summary-" + suffix,
                "summary-" + suffix + "@example.com",
                true,
                "sa-" + suffix.substring(0, 12),
                "Summary Author",
                null,
                Instant.now()
            )
        )
        val saved: CommunityPost = postRepository.saveAndFlush<CommunityPost>(
            wcwdfu.weasel.community.domain.CommunityPost(
                wcwdfu.weasel.community.domain.CommunityCategory.FREE,
                author,
                "summary title",
                objectMapper.readTree("{\"type\":\"doc\",\"content\":[]}"),
                "summary preview",
                1
            )
        )

        val projection = postRepository.findByCategoryAndDeletedAtIsNull<CommunityPostSummaryProjection>(
            CommunityCategory.FREE,
            PageRequest.of(0, 100),
            CommunityPostSummaryProjection::class.java
        ).stream().filter { value: CommunityPostSummaryProjection -> value.id == saved.id }.findFirst()
            .orElseThrow()

        Assertions.assertThat(projection.title).isEqualTo("summary title")
        Assertions.assertThat(projection.contentText).isEqualTo("summary preview")
        Assertions.assertThat(projection.author!!.id).isEqualTo(author.id)
    }
}
