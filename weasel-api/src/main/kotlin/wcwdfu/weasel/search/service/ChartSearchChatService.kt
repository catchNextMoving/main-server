package wcwdfu.weasel.search.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.chat.domain.ChatMessageRole

import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.infra.ChatMessageRepository
import wcwdfu.weasel.chat.storage.StoredChatAttachment
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties
import wcwdfu.weasel.search.domain.ChartSearchMode
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountTierService
import java.time.Instant

@Service
class ChartSearchChatService(
    private val searchRequestRepository: ChartSearchRequestRepository,
    private val messageRepository: ChatMessageRepository,
    private val jobLauncher: ChartSearchJobLauncher,
    private val streamService: ChartSearchStreamService,
    private val admissionPolicy: ChartSearchAdmissionPolicy,
    private val accountTierService: UserAccountTierService,
    private val executionIdentity: ChartSearchExecutionIdentity,
    private val executionProperties: ChartSearchExecutionProperties,
    private val engineAvailabilityService: SearchEngineAvailabilityService
) {
    fun createAssistantMessageIfSearch(
        user: UserAccount,
        thread: ChatThread,
        userMessage: ChatMessage?,
        prompt: String?,
        userContentJson: MutableMap<String, Any?>?,
        attachments: MutableList<ChatAttachment>?,
        storedAttachments: MutableList<StoredChatAttachment>?
    ): ChatMessage? {
        if (attachments == null || attachments.isEmpty()) return null

        val requestedSettings = ChartSearchSettings.from(userContentJson)
        val searchEngineId = engineAvailabilityService.resolve(
            user,
            requestedSettings.searchEngineVersion
        )
        val settings = requestedSettings.withSearchEngineVersion(searchEngineId)
        admissionPolicy.assertCanStart(user.id, thread.id!!)
        val searchRequest = ChartSearchRequest(
            user,
            accountTierService.resolve(user.id),
            searchEngineId!!,
            thread,
            userMessage,
            attachments.get(0),
            searchMode(prompt),
            null,
            settings.assetScope,
            settings.instrumentTypeScope,
            settings.productFormScope,
            settings.timeframeMode,
            null,
            settings.symbolMode,
            null,
            blankToNull(prompt),
            settings.resultLimit,
            settings.resultOffset,
            settings.toJson()
        )
        val now = Instant.now()
        searchRequest.reserveExecution(
            executionIdentity.ownerId(),
            executionProperties.leaseExpiresAt(now)
        )
        searchRequest.attachAnalysisImage(ChartSearchAnalysisImageReference.Companion.jsonFrom(storedAttachments))
        searchRequestRepository.saveAndFlush<ChartSearchRequest>(searchRequest)

        val message = "Search request accepted and waiting to start."
        val assistantContentJson = ChartSearchAssistantContent.running(searchRequest, message)

        val assistantMessage: ChatMessage = messageRepository.saveAndFlush<ChatMessage>(
            wcwdfu.weasel.chat.domain.ChatMessage(
                thread,
                null,
                wcwdfu.weasel.chat.domain.ChatMessageRole.ASSISTANT,
                message,
                assistantContentJson
            )
        )
        searchRequest.attachAssistantMessage(assistantMessage)
        searchRequestRepository.flush()
        val event = streamEvent(searchRequest, assistantMessage, assistantContentJson, null)
        afterCommit(Runnable {
            streamService.publish(user.id, thread.id, event)
            jobLauncher.launch(searchRequest.id)
        })
        return assistantMessage
    }

    private fun afterCommit(action: Runnable) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run()
            return
        }
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() { action.run() }
        })
    }

    private fun streamEvent(
        searchRequest: ChartSearchRequest,
        assistantMessage: ChatMessage,
        assistantContentJson: MutableMap<String, Any?>?,
        completedAt: Long?
    ): ChartSearchStreamEvent {
        return ChartSearchStreamEvent(
            searchRequest.id,
            searchRequest.thread!!.id,
            searchRequest.userMessage!!.id,
            assistantMessage.id,
            searchRequest.status!!.name,
            searchRequest.stage!!.name,
            assistantContentJson,
            completedAt
        )
    }

    private fun searchMode(prompt: String?): ChartSearchMode {
        return if (blankToNull(prompt) == null) ChartSearchMode.IMAGE_ONLY else ChartSearchMode.IMAGE_WITH_PROMPT
    }

    companion object {
        private fun blankToNull(value: String?): String? {
            if (value == null || value.isJavaBlank()) return null
            return value.trim { it <= ' ' }
        }
    }
}
