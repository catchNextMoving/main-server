package wcwdfu.weasel.chat.service

import java.util.Optional

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.http.HttpStatus
import org.springframework.test.util.ReflectionTestUtils
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.domain.ChatThreadStatus
import wcwdfu.weasel.chat.infra.ChatMessageRepository
import wcwdfu.weasel.chat.infra.ChatThreadRepository
import wcwdfu.weasel.search.service.ChartSearchCancellationService
import wcwdfu.weasel.search.service.ChartSearchChatService
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant
import java.util.*
import java.util.function.Consumer

class ChatServiceTest {
    private val userAccountService: UserAccountService =
        Mockito.mock<UserAccountService>(UserAccountService::class.java)
    private val threadRepository: ChatThreadRepository =
        Mockito.mock<ChatThreadRepository>(ChatThreadRepository::class.java)
    private val attachmentService: ChatAttachmentService? =
        Mockito.mock<ChatAttachmentService>(ChatAttachmentService::class.java)
    private val chartSearchCancellationService: ChartSearchCancellationService? =
        Mockito.mock<ChartSearchCancellationService>(ChartSearchCancellationService::class.java)
    private val chatService = ChatService(
        userAccountService,
        threadRepository,
        Mockito.mock<ChatMessageRepository>(ChatMessageRepository::class.java),
        attachmentService!!,
        ChatContentSupport(JsonMapper.builder().build()),
        Mockito.mock<ChatLimitPolicy>(ChatLimitPolicy::class.java),
        ChatResponseMapper(),
        Mockito.mock<ChartSearchChatService>(ChartSearchChatService::class.java),
        chartSearchCancellationService!!
    )

    @Test
    fun updatesOwnedThreadTitleAndReturnsUpdatedThread() {
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        val thread = thread(user, 10L, "old title")
        org.mockito.kotlin.whenever(
            threadRepository.findByIdAndUserAccountIdAndStatusNot(
                10L,
                7L,
                ChatThreadStatus.DELETED
            )
        )
            .thenReturn(Optional.of<ChatThread>(thread))

        val response = chatService.updateThreadTitle("google-sub", 10L, "  새   제목  ")

        Assertions.assertThat(thread.title).isEqualTo("새 제목")
        Assertions.assertThat(response!!.id).isEqualTo(10L)
        Assertions.assertThat(response.title).isEqualTo("새 제목")
        Mockito.verify<ChatThreadRepository>(threadRepository).flush()
    }

    @Test
    fun doesNotAllowUpdatingAnotherUsersThread() {
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(
            threadRepository.findByIdAndUserAccountIdAndStatusNot(
                10L,
                7L,
                ChatThreadStatus.DELETED
            )
        )
            .thenReturn(Optional.empty<ChatThread>())

        Assertions.assertThatThrownBy(ThrowingCallable {
            chatService.updateThreadTitle(
                "google-sub",
                10L,
                "new title"
            )
        })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(HttpStatus.NOT_FOUND)
                    Assertions.assertThat(exception.code).isEqualTo("CHAT_THREAD_NOT_FOUND")
                })
    }

    @Test
    fun deletingThreadCancelsActiveSearchesAndSchedulesAttachmentCleanup() {
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        val thread = thread(user, 10L, "search session")
        org.mockito.kotlin.whenever(
            threadRepository.findByIdAndUserAccountIdAndStatusNot(
                10L,
                7L,
                ChatThreadStatus.DELETED
            )
        )
            .thenReturn(Optional.of<ChatThread>(thread))

        chatService.deleteThread("google-sub", 10L)

        Assertions.assertThat<ChatThreadStatus?>(thread.status).isEqualTo(ChatThreadStatus.DELETED)
        Mockito.verify<ChartSearchCancellationService>(chartSearchCancellationService).cancelActiveForThread(10L)
        Mockito.verify<ChatAttachmentService>(attachmentService).deleteStoredForThreadAfterCommit(10L)
        Mockito.verify<ChatThreadRepository>(threadRepository).flush()
    }

    private fun thread(user: UserAccount?, id: Long?, title: String?): ChatThread {
        val thread = ChatThread(user, title)
        ReflectionTestUtils.setField(thread, "id", id)
        ReflectionTestUtils.setField(thread, "createdAt", Instant.parse("2026-08-26T00:00:00Z"))
        ReflectionTestUtils.setField(thread, "updatedAt", Instant.parse("2026-08-26T00:00:00Z"))
        ReflectionTestUtils.setField(thread, "lastMessageAt", Instant.parse("2026-08-26T00:00:00Z"))
        return thread
    }
}
