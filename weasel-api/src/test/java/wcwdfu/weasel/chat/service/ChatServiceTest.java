package wcwdfu.weasel.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import wcwdfu.weasel.chat.api.response.ChatThreadResponse;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.domain.ChatThreadStatus;
import wcwdfu.weasel.chat.infra.ChatMessageRepository;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.search.service.ChartSearchChatService;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;

class ChatServiceTest {

    private final UserAccountService userAccountService = mock(UserAccountService.class);
    private final ChatThreadRepository threadRepository = mock(ChatThreadRepository.class);
    private final ChatService chatService = new ChatService(
        userAccountService,
        threadRepository,
        mock(ChatMessageRepository.class),
        mock(ChatAttachmentService.class),
        new ChatContentSupport(JsonMapper.builder().build()),
        mock(ChatLimitPolicy.class),
        new ChatResponseMapper(),
        mock(ChartSearchChatService.class)
    );

    @Test
    void updatesOwnedThreadTitleAndReturnsUpdatedThread() {
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        ChatThread thread = thread(user, 10L, "old title");
        when(threadRepository.findByIdAndUserAccountIdAndStatusNot(10L, 7L, ChatThreadStatus.DELETED))
            .thenReturn(Optional.of(thread));

        ChatThreadResponse response = chatService.updateThreadTitle("google-sub", 10L, "  새   제목  ");

        assertThat(thread.getTitle()).isEqualTo("새 제목");
        assertThat(response.id()).isEqualTo(10L);
        assertThat(response.title()).isEqualTo("새 제목");
        verify(threadRepository).flush();
    }

    @Test
    void doesNotAllowUpdatingAnotherUsersThread() {
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);
        when(threadRepository.findByIdAndUserAccountIdAndStatusNot(10L, 7L, ChatThreadStatus.DELETED))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> chatService.updateThreadTitle("google-sub", 10L, "new title"))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                assertThat(exception.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                assertThat(exception.getCode()).isEqualTo("CHAT_THREAD_NOT_FOUND");
            });
    }

    private ChatThread thread(UserAccount user, Long id, String title) {
        ChatThread thread = new ChatThread(user, title);
        ReflectionTestUtils.setField(thread, "id", id);
        ReflectionTestUtils.setField(thread, "createdAt", Instant.parse("2026-08-26T00:00:00Z"));
        ReflectionTestUtils.setField(thread, "updatedAt", Instant.parse("2026-08-26T00:00:00Z"));
        ReflectionTestUtils.setField(thread, "lastMessageAt", Instant.parse("2026-08-26T00:00:00Z"));
        return thread;
    }
}
