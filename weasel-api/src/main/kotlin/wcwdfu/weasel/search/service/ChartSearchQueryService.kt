package wcwdfu.weasel.search.service

import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.chat.domain.ChatThreadStatus
import wcwdfu.weasel.chat.infra.ChatThreadRepository
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.util.function.Supplier

@Service
class ChartSearchQueryService(
    private val userAccountService: UserAccountService,
    private val searchRequestRepository: ChartSearchRequestRepository,
    private val threadRepository: ChatThreadRepository
) {
    @Transactional(readOnly = true)
    fun requestStatus(googleSub: String?, requestId: Long): ChartSearchStatusResponse {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val request = searchRequestRepository.findByIdAndUserAccountId(requestId, user.id)
            .orElseThrow<ChatApiException>(Supplier {
                ChatApiException(
                    HttpStatus.NOT_FOUND,
                    "CHART_SEARCH_REQUEST_NOT_FOUND",
                    "Chart search request was not found.",
                    java.util.Map.of<String, Any?>("requestId", requestId)
                )
            })

        return statusResponse(request)
    }

    @Transactional(readOnly = true)
    fun threadOwnerId(googleSub: String?, threadId: Long): Long? { return requireThreadOwner(googleSub, threadId).id }

    @Transactional(readOnly = true)
    fun threadSnapshot(googleSub: String?, threadId: Long): ChartSearchThreadSnapshot {
        val user = requireThreadOwner(googleSub, threadId)
        val requests = searchRequestRepository.findByThreadIdOrderByCreatedAtDescIdDesc(
            threadId,
            PageRequest.of(0, STREAM_SNAPSHOT_LIMIT)
        ).stream()
            .map<ChartSearchStatusResponse> { request: ChartSearchRequest -> this.statusResponse(request) }
            .toList()
        return ChartSearchThreadSnapshot(user.id, requests)
    }

    private fun requireThreadOwner(googleSub: String?, threadId: Long): UserAccount {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        threadRepository.findByIdAndUserAccountIdAndStatusNot(threadId, user.id, ChatThreadStatus.DELETED)
            .orElseThrow<ChatApiException>(Supplier {
                ChatApiException(
                    HttpStatus.NOT_FOUND,
                    "CHAT_THREAD_NOT_FOUND",
                    "Chat thread was not found.",
                    java.util.Map.of<String, Any?>("threadId", threadId)
                )
            })
        return user
    }

    private fun statusResponse(request: ChartSearchRequest): ChartSearchStatusResponse {
        return ChartSearchStatusResponse(
            request.id,
            request.thread!!.id,
            request.userMessage!!.id,
            if (request.assistantMessage == null) null else request.assistantMessage!!.id,
            request.status!!.name,
            request.stage!!.name,
            request.searchMode!!.name,
            if (request.assistantMessage == null) null else request.assistantMessage!!.contentJson,
            publicErrorCode(request),
            ChartSearchAssistantContent.publicErrorMessage(request),
            request.createdAt!!.getEpochSecond(),
            if (request.completedAt == null) null else request.completedAt!!.getEpochSecond()
        )
    }

    private fun publicErrorCode(request: ChartSearchRequest): String? {
        return if (request.status == ChartSearchRequestStatus.FAILED)
            ChartSearchErrorCode.from(request.errorCode).name
        else
            request.errorCode
    }

    companion object { private const val STREAM_SNAPSHOT_LIMIT = 50 }
}
