package wcwdfu.weasel.search.infra

import java.util.UUID
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.search.domain.ChartSearchAssetScope
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope
import wcwdfu.weasel.search.domain.ChartSearchMode
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode

import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.PageRequest
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.chat.domain.*
import wcwdfu.weasel.search.domain.*
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.util.*

@Tag("medium")
@SpringBootTest
@Transactional
class RejectedChartImageRepositoryIntegrationTest {
    @Autowired
    private lateinit var entityManager: EntityManager

    @Autowired
    private lateinit var repository: ChartSearchRequestRepository

    @Test
    fun cleanupFindsPersistedRejectionsUntilContentDeletionSucceeds() {
        val suffix = UUID.randomUUID().toString()
        val user = UserAccount(
            "rejected-image-" + suffix, suffix + "@example.com", true,
            "image-" + suffix.substring(0, 8), "Image Test", null, Instant.now()
        )
        entityManager.persist(user)
        val thread = ChatThread(user, "image validation")
        entityManager.persist(thread)
        val message = ChatMessage(thread, user, ChatMessageRole.USER, "", null)
        entityManager.persist(message)
        val attachment = ChatAttachment(
            message, ChatAttachmentType.IMAGE, "LOCAL", "test/display.jpg", "upload.png",
            "image/jpeg", 100L, 10, 10, null, java.util.Map.of<String, Any?>(
                "variants", java.util.Map.of<String?, MutableMap<String, String>?>(
                    "preview", java.util.Map.of<String, String>("storageKey", "test/preview.jpg")
                )
            )
        )
        entityManager.persist(attachment)
        val request = ChartSearchRequest(
            user, AccountTier.FREE, thread, message, attachment, ChartSearchMode.IMAGE_ONLY, null,
            ChartSearchAssetScope.ANY_ASSET_CLASS, ChartSearchInstrumentTypeScope.ANY,
            ChartSearchTimeframeMode.ANY_TIMEFRAME, null, ChartSearchSymbolMode.ANY_SYMBOL,
            null, null, 20, 0, null
        )
        entityManager.persist(request)
        request.markNeedsInput("SEARCH_NEEDS_INPUT", "Missing symbol.")
        entityManager.flush()
        val requestId = request.id
        val batch = PageRequest.of(0, 1000)
        Assertions.assertThat<Long?>(repository.findTerminalIdsWithUndeletedRejectedImages(batch))
            .doesNotContain(requestId)

        request.requireImageReplacement("Please attach another image.")
        entityManager.flush()
        entityManager.clear()

        Assertions.assertThat<Long?>(repository.findTerminalIdsWithUndeletedRejectedImages(batch)).contains(requestId)
        val reloaded = repository.findById(requestId!!).orElseThrow()
        Assertions.assertThat(reloaded.getImageAttachment().isImageReplacementRequired).isTrue()
        Assertions.assertThat<String?, Any?>(reloaded.getImageAttachment().metadataJson).containsKey("variants")
        reloaded.getImageAttachment().markContentDeleted(Instant.now())
        entityManager.flush()
        entityManager.clear()

        Assertions.assertThat<Long?>(repository.findTerminalIdsWithUndeletedRejectedImages(batch))
            .doesNotContain(requestId)
        Assertions.assertThat(repository.findById(requestId).orElseThrow().getImageAttachment().isContentDeleted)
            .isTrue()
    }
}
