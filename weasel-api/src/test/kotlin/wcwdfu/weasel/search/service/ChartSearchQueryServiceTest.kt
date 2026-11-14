package wcwdfu.weasel.search.service

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.data.domain.Pageable
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.domain.ChatThreadStatus
import wcwdfu.weasel.chat.infra.ChatThreadRepository
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse
import wcwdfu.weasel.search.domain.ChartSearchMode
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.domain.ChartSearchStage
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant
import java.util.*

class ChartSearchQueryServiceTest {
    private val userAccountService: UserAccountService =
        Mockito.mock<UserAccountService>(UserAccountService::class.java)
    private val searchRequestRepository: ChartSearchRequestRepository = Mockito.mock<ChartSearchRequestRepository>(
        ChartSearchRequestRepository::class.java
    )
    private val threadRepository: ChatThreadRepository =
        Mockito.mock<ChatThreadRepository>(ChatThreadRepository::class.java)
    private val service = ChartSearchQueryService(
        userAccountService,
        searchRequestRepository,
        threadRepository
    )

    @Test
    fun failedStatusDoesNotExposeTheInternalErrorMessage() {
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        val request: ChartSearchRequest = Mockito.mock<ChartSearchRequest>(ChartSearchRequest::class.java)
        val thread: ChatThread = Mockito.mock<ChatThread>(ChatThread::class.java)
        val userMessage: ChatMessage = Mockito.mock<ChatMessage>(ChatMessage::class.java)
        val createdAt = Instant.parse("2026-08-24T00:00:00Z")
        val completedAt = Instant.parse("2026-08-24T00:00:01Z")

        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(user.id).thenReturn(1L)
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdAndUserAccountId(100L, 1L))
            .thenReturn(
                Optional.of<ChartSearchRequest>(request)
            )
        org.mockito.kotlin.whenever(request.id).thenReturn(100L)
        org.mockito.kotlin.whenever(request.thread).thenReturn(thread)
        org.mockito.kotlin.whenever(thread.id).thenReturn(10L)
        org.mockito.kotlin.whenever(request.userMessage).thenReturn(userMessage)
        org.mockito.kotlin.whenever(userMessage.id).thenReturn(20L)
        org.mockito.kotlin.whenever(request.status).thenReturn(ChartSearchRequestStatus.FAILED)
        org.mockito.kotlin.whenever(request.stage).thenReturn(ChartSearchStage.FAILED)
        org.mockito.kotlin.whenever(request.searchMode).thenReturn(ChartSearchMode.IMAGE_ONLY)
        org.mockito.kotlin.whenever(request.errorCode).thenReturn("market_data_lookup_failed")
        org.mockito.kotlin.whenever(request.errorMessage)
            .thenReturn("Required market candle data could not be loaded.")
        org.mockito.kotlin.whenever(request.createdAt).thenReturn(createdAt)
        org.mockito.kotlin.whenever(request.completedAt).thenReturn(completedAt)

        val response = service.requestStatus("google-sub", 100L)

        Assertions.assertThat(response.errorCode).isEqualTo("UNKNOWN_SEARCH_ERROR")
        Assertions.assertThat(response.errorMessage).isNull()
    }

    @Test
    fun failedStatusReturnsTheSamePersistedPublicCodeInPolling() {
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        val request: ChartSearchRequest = Mockito.mock<ChartSearchRequest>(ChartSearchRequest::class.java)
        val thread: ChatThread = Mockito.mock<ChatThread>(ChatThread::class.java)
        val userMessage: ChatMessage = Mockito.mock<ChatMessage>(ChatMessage::class.java)
        val assistantMessage: ChatMessage = Mockito.mock<ChatMessage>(ChatMessage::class.java)
        val content = LinkedHashMap<String, Any?>()
        content.put("status", "FAILED")
        content.put("message", null)
        content.put("errorCode", "SEARCH_ENGINE_UNAVAILABLE")

        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(user.id).thenReturn(1L)
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdAndUserAccountId(100L, 1L))
            .thenReturn(
                Optional.of<ChartSearchRequest>(request)
            )
        org.mockito.kotlin.whenever(request.id).thenReturn(100L)
        org.mockito.kotlin.whenever(request.thread).thenReturn(thread)
        org.mockito.kotlin.whenever(thread.id).thenReturn(10L)
        org.mockito.kotlin.whenever(request.userMessage).thenReturn(userMessage)
        org.mockito.kotlin.whenever(userMessage.id).thenReturn(20L)
        org.mockito.kotlin.whenever(request.assistantMessage).thenReturn(assistantMessage)
        org.mockito.kotlin.whenever(assistantMessage.id).thenReturn(30L)
        org.mockito.kotlin.whenever(assistantMessage.contentJson).thenReturn(content)
        org.mockito.kotlin.whenever(request.status).thenReturn(ChartSearchRequestStatus.FAILED)
        org.mockito.kotlin.whenever(request.stage).thenReturn(ChartSearchStage.FAILED)
        org.mockito.kotlin.whenever(request.searchMode).thenReturn(ChartSearchMode.IMAGE_ONLY)
        org.mockito.kotlin.whenever(request.errorCode).thenReturn("SEARCH_ENGINE_UNAVAILABLE")
        org.mockito.kotlin.whenever(request.errorMessage).thenReturn(
            "Search engine reported market_symbol_lookup_failed: internal database failure."
        )
        org.mockito.kotlin.whenever(request.createdAt).thenReturn(Instant.parse("2026-09-17T20:57:32Z"))
        org.mockito.kotlin.whenever(request.completedAt).thenReturn(Instant.parse("2026-09-17T20:57:33Z"))

        val response = service.requestStatus("google-sub", 100L)

        Assertions.assertThat(response.errorCode).isEqualTo("SEARCH_ENGINE_UNAVAILABLE")
        Assertions.assertThat<String?, Any?>(response.assistantContentJson)
            .containsEntry("errorCode", response.errorCode)
            .doesNotContainKey("errorMessage")
        Assertions.assertThat(response.errorMessage).isNull()
    }

    @Test
    fun imageReplacementIsPreservedInPollingAndReconnectSnapshots() {
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        val request: ChartSearchRequest = Mockito.mock<ChartSearchRequest>(ChartSearchRequest::class.java)
        val thread: ChatThread = Mockito.mock<ChatThread>(ChatThread::class.java)
        val userMessage: ChatMessage? = Mockito.mock<ChatMessage>(ChatMessage::class.java)
        val assistantMessage: ChatMessage = Mockito.mock<ChatMessage>(ChatMessage::class.java)
        val content = java.util.Map.of<String, Any?>(
            "status",
            "NEEDS_INPUT",
            "errorCode",
            "IMAGE_REPLACEMENT_REQUIRED",
            "missingFields",
            mutableListOf<String>("image"),
            "warnings",
            java.util.List.of<MutableMap<String, String>?>(java.util.Map.of<String, String>("code", "image_replacement_required"))
        )
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(user.id).thenReturn(1L)
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdAndUserAccountId(100L, 1L))
            .thenReturn(
                Optional.of<ChartSearchRequest>(request)
            )
        org.mockito.kotlin.whenever(
            threadRepository.findByIdAndUserAccountIdAndStatusNot(
                10L, 1L, ChatThreadStatus.DELETED
            )
        ).thenReturn(Optional.of<ChatThread>(thread))
        org.mockito.kotlin.whenever(
            searchRequestRepository.findByThreadIdOrderByCreatedAtDescIdDesc(
                org.mockito.kotlin.eq(10L), org.mockito.kotlin.anyOrNull<Pageable>()
            )
        ).thenReturn(java.util.List.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(request.id).thenReturn(100L)
        org.mockito.kotlin.whenever(request.thread).thenReturn(thread)
        org.mockito.kotlin.whenever(thread.id).thenReturn(10L)
        org.mockito.kotlin.whenever(request.userMessage).thenReturn(userMessage)
        org.mockito.kotlin.whenever(request.assistantMessage).thenReturn(assistantMessage)
        org.mockito.kotlin.whenever(assistantMessage.contentJson).thenReturn(content)
        org.mockito.kotlin.whenever(request.status).thenReturn(ChartSearchRequestStatus.NEEDS_INPUT)
        org.mockito.kotlin.whenever(request.stage).thenReturn(ChartSearchStage.ANALYZING_IMAGE)
        org.mockito.kotlin.whenever(request.searchMode).thenReturn(ChartSearchMode.IMAGE_ONLY)
        org.mockito.kotlin.whenever(request.errorCode).thenReturn("IMAGE_REPLACEMENT_REQUIRED")
        org.mockito.kotlin.whenever(request.errorMessage).thenReturn("Internal image replacement diagnostic.")
        org.mockito.kotlin.whenever(request.createdAt).thenReturn(Instant.now())
        org.mockito.kotlin.whenever(request.completedAt).thenReturn(Instant.now())

        val response = service.requestStatus("google-sub", 100L)

        Assertions.assertThat(response.status).isEqualTo("NEEDS_INPUT")
        Assertions.assertThat(response.errorCode).isEqualTo("IMAGE_REPLACEMENT_REQUIRED")
        Assertions.assertThat(response.errorMessage).isNull()
        Assertions.assertThat<String?, Any?>(response.assistantContentJson).isEqualTo(content)
        Assertions.assertThat<ChartSearchStatusResponse?>(service.threadSnapshot("google-sub", 10L).requests)
            .containsExactly(response)
    }
}
