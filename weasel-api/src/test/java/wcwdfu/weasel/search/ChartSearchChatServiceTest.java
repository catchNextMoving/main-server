package wcwdfu.weasel.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatMessageRepository;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;
import wcwdfu.weasel.chat.storage.StoredImageVariant;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity;
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.search.service.ChartSearchAdmissionPolicy;
import wcwdfu.weasel.search.service.ChartSearchChatService;
import wcwdfu.weasel.search.service.ChartSearchJobLauncher;
import wcwdfu.weasel.search.service.ChartSearchStreamService;
import wcwdfu.weasel.user.account.domain.UserAccount;

class ChartSearchChatServiceTest {

    private final ChartSearchRequestRepository searchRequestRepository =
        org.mockito.Mockito.mock(ChartSearchRequestRepository.class);
    private final ChatMessageRepository messageRepository = org.mockito.Mockito.mock(ChatMessageRepository.class);
    private final ChartSearchJobLauncher jobLauncher = org.mockito.Mockito.mock(ChartSearchJobLauncher.class);
    private final ChartSearchStreamService streamService = org.mockito.Mockito.mock(ChartSearchStreamService.class);
    private final ChartSearchAdmissionPolicy admissionPolicy = org.mockito.Mockito.mock(ChartSearchAdmissionPolicy.class);
    private final ChartSearchExecutionIdentity executionIdentity = new ChartSearchExecutionIdentity();
    private final ChartSearchExecutionProperties executionProperties = new ChartSearchExecutionProperties(120, 100);

    @Test
    void searchSettingsDefaultAssetScopeIsAnyAssetClass() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher,
            streamService,
            admissionPolicy,
            executionIdentity,
            executionProperties
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        stubSearchPersistence(100L, 200L);

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            null,
            List.of(attachment),
            List.of(storedAttachment())
        );

        ArgumentCaptor<ChartSearchRequest> captor = ArgumentCaptor.forClass(ChartSearchRequest.class);
        verify(searchRequestRepository).saveAndFlush(captor.capture());
        ChartSearchRequest request = captor.getValue();
        assertThat(request.getAssetScope()).isEqualTo(ChartSearchAssetScope.ANY_ASSET_CLASS);
        assertThat(request.getSearchSettingsJson()).containsEntry("assetScope", "ANY_ASSET_CLASS");
        assertThat(request.getSearchSettingsJson()).containsEntry("searchProfile", "fixed_window");
        assertThat(request.getAnalysisImageJson()).containsEntry("storageKey", "analysis-images/test/analysis.jpg");
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.PENDING);
        assertThat(request.getExecutionOwner()).isEqualTo(executionIdentity.ownerId());
        assertThat(request.getLeaseExpiresAt()).isNotNull();
        ArgumentCaptor<ChatMessage> messageCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageRepository).saveAndFlush(messageCaptor.capture());
        assertThat(messageCaptor.getValue().getContentJson())
            .containsEntry("status", "RUNNING")
            .containsEntry("stage", "REQUEST_ACCEPTED")
            .containsEntry("inputPattern", null)
            .containsEntry("resultSet", null);
        verify(admissionPolicy).assertCanStart(1L, 10L);
        verify(jobLauncher).launch(100L);
    }

    @Test
    void searchSettingsAcceptsFixedWindowSearchProfile() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher,
            streamService,
            admissionPolicy,
            executionIdentity,
            executionProperties
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        stubSearchPersistence(101L, 201L);

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            Map.of("searchPreferences", Map.of("searchProfile", "fixed_window")),
            List.of(attachment),
            List.of(storedAttachment())
        );

        ArgumentCaptor<ChartSearchRequest> captor = ArgumentCaptor.forClass(ChartSearchRequest.class);
        verify(searchRequestRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getSearchSettingsJson()).containsEntry("searchProfile", "fixed_window");
        verify(jobLauncher).launch(101L);
    }

    @Test
    void searchSettingsRejectsUnsupportedSearchProfile() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher,
            streamService,
            admissionPolicy,
            executionIdentity,
            executionProperties
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        stubSearchPersistence(102L, 202L);

        assertThatThrownBy(() -> service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            Map.of("searchPreferences", Map.of("searchProfile", "multi_scale")),
            List.of(attachment),
            List.of(storedAttachment())
        ))
            .isInstanceOf(ChatApiException.class)
            .hasMessage("Unsupported searchProfile. Supported values: fixed_window.")
            .satisfies(exception -> {
                ChatApiException apiException = (ChatApiException) exception;
                assertThat(apiException.getCode()).isEqualTo("CHAT_SEARCH_INVALID_PREFERENCE");
                assertThat(apiException.getDetails()).containsEntry("field", "searchProfile");
                assertThat(apiException.getDetails()).containsEntry("value", "multi_scale");
            });
    }

    private void stubSearchPersistence(long requestId, long assistantMessageId) {
        when(searchRequestRepository.saveAndFlush(any(ChartSearchRequest.class))).thenAnswer(invocation -> {
            ChartSearchRequest request = invocation.getArgument(0);
            ReflectionTestUtils.setField(request, "id", requestId);
            return request;
        });
        when(messageRepository.saveAndFlush(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage assistantMessage = invocation.getArgument(0);
            ReflectionTestUtils.setField(assistantMessage, "id", assistantMessageId);
            ReflectionTestUtils.setField(assistantMessage, "createdAt", Instant.parse("2026-06-13T00:00:00Z"));
            return assistantMessage;
        });
    }

    private UserAccount user() {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        );
        ReflectionTestUtils.setField(user, "id", 1L);
        return user;
    }

    private ChatThread thread(UserAccount user) {
        ChatThread thread = new ChatThread(user, "thread");
        ReflectionTestUtils.setField(thread, "id", 10L);
        return thread;
    }

    private ChatMessage message(ChatThread thread, UserAccount user) {
        ChatMessage message = new ChatMessage(thread, user, ChatMessageRole.USER, "", null);
        ReflectionTestUtils.setField(message, "id", 20L);
        ReflectionTestUtils.setField(message, "createdAt", Instant.parse("2026-06-13T00:00:00Z"));
        return message;
    }

    private ChatAttachment attachment(ChatMessage message) {
        ChatAttachment attachment = new ChatAttachment(
            message,
            ChatAttachmentType.IMAGE,
            "LOCAL",
            "chat-attachments/test/display.jpg",
            "chart.png",
            "image/jpeg",
            100L,
            100,
            100,
            "sha256",
            null
        );
        ReflectionTestUtils.setField(attachment, "id", 30L);
        return attachment;
    }

    private StoredChatAttachment storedAttachment() {
        return new StoredChatAttachment(
            "IMAGE",
            "LOCAL",
            "chat-attachments/test/display.jpg",
            "chart.png",
            "image/jpeg",
            100L,
            100,
            100,
            "sha256",
            Map.of(),
            List.of(
                "chat-attachments/test/display.jpg",
                "chat-attachments/test/preview.jpg",
                "analysis-images/test/analysis.jpg"
            ),
            new StoredImageVariant(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "analysis.jpg",
                "image/jpeg",
                120L,
                200,
                200,
                "analysis-sha256"
            )
        );
    }
}
