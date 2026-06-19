package wcwdfu.weasel.search;

import static org.assertj.core.api.Assertions.assertThat;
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
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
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

    @Test
    void searchSettingsDefaultAssetScopeIsAnyAssetClass() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher,
            streamService
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        when(searchRequestRepository.saveAndFlush(any(ChartSearchRequest.class))).thenAnswer(invocation -> {
            ChartSearchRequest request = invocation.getArgument(0);
            ReflectionTestUtils.setField(request, "id", 100L);
            return request;
        });
        when(messageRepository.saveAndFlush(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage assistantMessage = invocation.getArgument(0);
            ReflectionTestUtils.setField(assistantMessage, "id", 200L);
            ReflectionTestUtils.setField(assistantMessage, "createdAt", Instant.parse("2026-06-13T00:00:00Z"));
            return assistantMessage;
        });

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            null,
            List.of(attachment)
        );

        ArgumentCaptor<ChartSearchRequest> captor = ArgumentCaptor.forClass(ChartSearchRequest.class);
        verify(searchRequestRepository).saveAndFlush(captor.capture());
        ChartSearchRequest request = captor.getValue();
        assertThat(request.getAssetScope()).isEqualTo(ChartSearchAssetScope.ANY_ASSET_CLASS);
        assertThat(request.getSearchSettingsJson()).containsEntry("assetScope", "ANY_ASSET_CLASS");
        assertThat(request.getSearchSettingsJson()).containsEntry("searchProfile", "fixed_window");
        verify(jobLauncher).launch(100L);
    }

    @Test
    void searchSettingsAcceptsMultiScaleSearchProfile() {
        ChartSearchChatService service = new ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher,
            streamService
        );
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        when(searchRequestRepository.saveAndFlush(any(ChartSearchRequest.class))).thenAnswer(invocation -> {
            ChartSearchRequest request = invocation.getArgument(0);
            ReflectionTestUtils.setField(request, "id", 101L);
            return request;
        });
        when(messageRepository.saveAndFlush(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage assistantMessage = invocation.getArgument(0);
            ReflectionTestUtils.setField(assistantMessage, "id", 201L);
            ReflectionTestUtils.setField(assistantMessage, "createdAt", Instant.parse("2026-06-13T00:00:00Z"));
            return assistantMessage;
        });

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            Map.of("searchPreferences", Map.of("searchProfile", "multi_scale")),
            List.of(attachment)
        );

        ArgumentCaptor<ChartSearchRequest> captor = ArgumentCaptor.forClass(ChartSearchRequest.class);
        verify(searchRequestRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getSearchSettingsJson()).containsEntry("searchProfile", "multi_scale");
        verify(jobLauncher).launch(101L);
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
}
