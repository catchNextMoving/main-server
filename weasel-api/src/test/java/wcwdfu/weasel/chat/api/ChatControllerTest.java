package wcwdfu.weasel.chat.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.user.OAuth2User;
import wcwdfu.weasel.chat.api.request.UpdateChatThreadTitleRequest;
import wcwdfu.weasel.chat.api.response.ChatThreadResponse;
import wcwdfu.weasel.chat.service.ChatService;

class ChatControllerTest {

    private final ChatService chatService = mock(ChatService.class);
    private final ChatController controller = new ChatController(chatService);

    @Test
    void updatesThreadTitleFromJsonRequest() {
        OAuth2User principal = mock(OAuth2User.class);
        ChatThreadResponse expected = mock(ChatThreadResponse.class);
        when(principal.getAttribute("sub")).thenReturn("google-sub");
        when(chatService.updateThreadTitle("google-sub", 10L, "새 제목")).thenReturn(expected);

        ChatThreadResponse response = controller.updateThreadTitle(
            principal,
            10L,
            new UpdateChatThreadTitleRequest("새 제목")
        );

        assertThat(response).isSameAs(expected);
        verify(chatService).updateThreadTitle("google-sub", 10L, "새 제목");
    }
}
