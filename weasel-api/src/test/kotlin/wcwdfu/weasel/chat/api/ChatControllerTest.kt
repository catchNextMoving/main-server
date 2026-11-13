package wcwdfu.weasel.chat.api

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.security.oauth2.core.user.OAuth2User
import wcwdfu.weasel.chat.api.request.UpdateChatThreadTitleRequest
import wcwdfu.weasel.chat.api.response.ChatThreadResponse
import wcwdfu.weasel.chat.service.ChatService

class ChatControllerTest {
    private val chatService: ChatService = Mockito.mock<ChatService>(ChatService::class.java)
    private val controller = ChatController(chatService)

    @Test
    fun updatesThreadTitleFromJsonRequest() {
        val principal: OAuth2User = Mockito.mock<OAuth2User>(OAuth2User::class.java)
        val expected: ChatThreadResponse? = Mockito.mock<ChatThreadResponse>(ChatThreadResponse::class.java)
        org.mockito.kotlin.whenever(principal.getAttribute<Any>("sub")).thenReturn("google-sub")
        org.mockito.kotlin.whenever(chatService.updateThreadTitle("google-sub", 10L, "새 제목"))
            .thenReturn(expected)

        val response = controller.updateThreadTitle(
            principal,
            10L,
            UpdateChatThreadTitleRequest("새 제목")
        )

        Assertions.assertThat<ChatThreadResponse?>(response).isSameAs(expected)
        Mockito.verify<ChatService>(chatService).updateThreadTitle("google-sub", 10L, "새 제목")
    }
}
