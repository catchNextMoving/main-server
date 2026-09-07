package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.AccountTier;

@Tag("medium")
@SpringBootTest
@Transactional
class RejectedChartImageRepositoryIntegrationTest {

    @Autowired private EntityManager entityManager;
    @Autowired private ChartSearchRequestRepository repository;

    @Test
    void cleanupFindsPersistedRejectionsUntilContentDeletionSucceeds() {
        String suffix = UUID.randomUUID().toString();
        UserAccount user = new UserAccount(
            "rejected-image-" + suffix, suffix + "@example.com", true,
            "image-" + suffix.substring(0, 8), "Image Test", null, Instant.now()
        );
        entityManager.persist(user);
        ChatThread thread = new ChatThread(user, "image validation");
        entityManager.persist(thread);
        ChatMessage message = new ChatMessage(thread, user, ChatMessageRole.USER, "", null);
        entityManager.persist(message);
        ChatAttachment attachment = new ChatAttachment(
            message, ChatAttachmentType.IMAGE, "LOCAL", "test/display.jpg", "upload.png",
            "image/jpeg", 100L, 10, 10, null, Map.of("variants", Map.of(
                "preview", Map.of("storageKey", "test/preview.jpg")
            ))
        );
        entityManager.persist(attachment);
        ChartSearchRequest request = new ChartSearchRequest(
            user, AccountTier.FREE, thread, message, attachment, ChartSearchMode.IMAGE_ONLY, null,
            ChartSearchAssetScope.ANY_ASSET_CLASS, ChartSearchInstrumentTypeScope.ANY,
            ChartSearchTimeframeMode.ANY_TIMEFRAME, null, ChartSearchSymbolMode.ANY_SYMBOL,
            null, null, 20, 0, null
        );
        entityManager.persist(request);
        request.markNeedsInput("SEARCH_NEEDS_INPUT", "Missing symbol.");
        entityManager.flush();
        Long requestId = request.getId();
        PageRequest batch = PageRequest.of(0, 1000);
        assertThat(repository.findTerminalIdsWithUndeletedRejectedImages(batch)).doesNotContain(requestId);

        request.requireImageReplacement("Please attach another image.");
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findTerminalIdsWithUndeletedRejectedImages(batch)).contains(requestId);
        ChartSearchRequest reloaded = repository.findById(requestId).orElseThrow();
        assertThat(reloaded.getImageAttachment().isImageReplacementRequired()).isTrue();
        assertThat(reloaded.getImageAttachment().getMetadataJson()).containsKey("variants");
        reloaded.getImageAttachment().markContentDeleted(Instant.now());
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findTerminalIdsWithUndeletedRejectedImages(batch)).doesNotContain(requestId);
        assertThat(repository.findById(requestId).orElseThrow().getImageAttachment().isContentDeleted()).isTrue();
    }
}
