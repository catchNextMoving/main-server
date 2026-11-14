package wcwdfu.weasel.search.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import wcwdfu.weasel.search.infra.ChartSearchResultSetRepository
import wcwdfu.weasel.search.infra.SearchEngineClient
import wcwdfu.weasel.search.infra.SearchEngineFailureCodeMapper
import wcwdfu.weasel.search.infra.SearchEngineResultsRequest
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.domain.ChatThreadStatus
import wcwdfu.weasel.chat.infra.ChatThreadRepository
import wcwdfu.weasel.chat.service.ChatAttachmentService
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.domain.ChartSearchResultSet
import wcwdfu.weasel.search.infra.*
import java.time.Instant
import java.util.function.Consumer
import java.util.function.Function
import java.util.function.Supplier

@Service
class ChartSearchJobService(
    private val searchRequestRepository: ChartSearchRequestRepository,
    private val resultSetRepository: ChartSearchResultSetRepository,
    private val threadRepository: ChatThreadRepository,
    private val streamService: ChartSearchStreamService,
    private val attachmentStorage: ChatAttachmentStorage,
    private val attachmentService: ChatAttachmentService,
    private val searchEngineClient: SearchEngineClient,
    private val executionIdentity: ChartSearchExecutionIdentity,
    private val executionProperties: ChartSearchExecutionProperties,
    private val metrics: ChartSearchMetrics,
    transactionManager: PlatformTransactionManager
) {
    private val transactionTemplate: TransactionTemplate
    private val requiresNewTransactionTemplate: TransactionTemplate

    init {
        this.transactionTemplate = TransactionTemplate(transactionManager)
        this.requiresNewTransactionTemplate = TransactionTemplate(transactionManager)
        this.requiresNewTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW)
    }

    fun start(searchRequestId: Long?): Boolean {
        val started = transactionTemplate.execute<Boolean?>(TransactionCallback { status: TransactionStatus ->
            val request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Search request was not found.") })
            if (request.status != ChartSearchRequestStatus.PENDING) return@TransactionCallback false
            if (executionIdentity.ownerId() != request.executionOwner) return@TransactionCallback false

            val now = Instant.now()
            request.markRunning(
                executionIdentity.ownerId(),
                now,
                executionProperties.leaseExpiresAt(now)
            )
            val message = "Searching similar historical chart windows."
            val assistantMessage = request.assistantMessage
            val assistantContentJson = ChartSearchAssistantContent.running(request, message)
            assistantMessage!!.replaceContent(message, assistantContentJson)
            updateThreadPreview(request.thread!!, assistantMessage, message)
            publishAfterCommit(request, assistantMessage, assistantContentJson)
            true
        })
        return true == started
    }

    fun completeWithSearchEngine(searchRequestId: Long) {
        val input = loadJobInput(searchRequestId)
        if (input == null) return

        try {
            val image = loadImage(input.imageReference!!)
            val inputPatternResponse =
                searchEngineClient.inputPattern(input.request!!, image.filename, image.content!!)
            if (isCancelled(searchRequestId)) return
            checkNotNull(inputPatternResponse) { "Search engine input pattern response was empty." }
            if ("needs_clarification" == inputPatternResponse.status) {
                completeWithNeedsInput(searchRequestId, inputPatternResponse)
                return
            }
            if ("ok" != inputPatternResponse.status) {
                completeWithFailedResponse(searchRequestId, inputPatternResponse)
                return
            }
            ChartSearchProgressiveContract.requirePayload(
                inputPatternResponse,
                "input_pattern",
                ChartSearchResultPayloadMapper.inputPattern(inputPatternResponse)
            )
            ChartSearchProgressiveContract.requirePayload(
                inputPatternResponse,
                "search_context",
                ChartSearchResultPayloadMapper.searchContext(inputPatternResponse)
            )
            ChartSearchProgressiveContract.validateEffectiveOptions(inputPatternResponse)
            val missingScopedMetadata = ChartSearchScopeMetadataValidator.missingRequiredMetadata(
                input.request,
                ChartSearchResultPayloadMapper.inputPattern(inputPatternResponse)!!
            )
            if (!missingScopedMetadata!!.isEmpty()) {
                completeWithNeedsInput(searchRequestId, inputPatternResponse, missingScopedMetadata)
                return
            }

            val resultsRequest = saveInputPattern(searchRequestId, inputPatternResponse)
            if (resultsRequest == null) return
            if (!isRunning(searchRequestId)) return

            val resultsResponse = searchEngineClient.results(resultsRequest)
            if (isCancelled(searchRequestId)) return
            checkNotNull(resultsResponse) { "Search engine results response was empty." }
            if ("needs_clarification" == resultsResponse.status) {
                completeWithNeedsInput(searchRequestId, resultsResponse)
                return
            }
            if ("ok" != resultsResponse.status && "not_found" != resultsResponse.status) {
                completeWithFailedResponse(searchRequestId, resultsResponse)
                return
            }
            ChartSearchProgressiveContract.requirePayload(resultsResponse, "result_set", resultsResponse.resultSet)

            completeWithResults(searchRequestId, resultsResponse)
        } finally {
            cleanupRejectedImage(searchRequestId)
            deleteAnalysisImage(searchRequestId, input.analysisImage())
        }
    }

    private fun loadJobInput(searchRequestId: Long): JobInput? {
        return transactionTemplate.execute<JobInput?>(TransactionCallback { status: TransactionStatus ->
            val request = searchRequestRepository.findById(searchRequestId)
                .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Search request was not found.") })
            if (request.status != ChartSearchRequestStatus.RUNNING) return@TransactionCallback null
            JobInput(
                SearchEngineSearchRequest.Companion.from(request),
                imageReference(request)
            )
        })
    }

    private fun saveInputPattern(
        searchRequestId: Long?,
        response: SearchEngineSearchResponse
    ): SearchEngineResultsRequest? {
        return transactionTemplate.execute<SearchEngineResultsRequest?>(TransactionCallback { status: TransactionStatus ->
            val request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Search request was not found.") })
            if (request.status != ChartSearchRequestStatus.RUNNING) return@TransactionCallback null
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response))
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response))
            val effectiveOptions = if (response.effectiveSearchOptions == null)
                SearchEngineSearchRequest.Companion.from(request).searchOptions
            else
                response.effectiveSearchOptions
            request.attachEffectiveSearchOptions(
                effectiveOptions,
                response.effectiveSearchOptionsHash
            )
            request.renewExecutionLease(
                executionIdentity.ownerId(),
                executionProperties.leaseExpiresAt(Instant.now())
            )

            val message = "Input chart pattern is ready. Searching similar historical chart windows."
            val assistantMessage = request.assistantMessage
            val assistantContentJson = ChartSearchAssistantContent.running(request, message)
            assistantMessage!!.replaceContent(message, assistantContentJson)
            updateThreadPreview(request.thread!!, assistantMessage, message)
            publishAfterCommit(request, assistantMessage, assistantContentJson)
            SearchEngineResultsRequest.Companion.from(request)
        })
    }

    private fun completeWithResults(searchRequestId: Long?, response: SearchEngineSearchResponse) {
        transactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
            val request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Search request was not found.") })
            if (request.status != ChartSearchRequestStatus.RUNNING) return@Consumer
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response))
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response))

            val resultCount = ChartSearchResultPayloadMapper.resultCount(response)
            val summary = ChartSearchResultPayloadMapper.summary(response, resultCount)
            val resultSetJson = ChartSearchResultPayloadMapper.resultSet(response, resultCount, summary)

            resultSetRepository.findBySearchRequestId(request.id)
                .ifPresentOrElse(
                    Consumer { resultSet: ChartSearchResultSet ->
                        resultSet.replaceResults(
                            resultCount,
                            summary,
                            resultSetJson
                        )
                    },
                    Runnable {
                        resultSetRepository.save<ChartSearchResultSet>(
                            ChartSearchResultSet(
                                request,
                                resultCount,
                                summary,
                                resultSetJson
                            )
                        )
                    }
                )

            request.attachAnalysisData(null, null, ChartSearchResultPayloadMapper.queryFeature(response))
            val message = if (resultCount == 0)
                "No similar historical chart windows were found."
            else
                "Found " + resultCount + " similar historical chart windows."
            val assistantMessage = request.assistantMessage
            request.markSucceeded(assistantMessage)
            val assistantContentJson =
                ChartSearchAssistantContent.succeeded(request, message, resultSetJson)
            assistantMessage!!.replaceContent(message, assistantContentJson)
            updateThreadPreview(request.thread!!, assistantMessage, message)
            publishAfterCommit(request, assistantMessage, assistantContentJson)
        })
    }

    private fun completeWithFailedResponse(searchRequestId: Long?, response: SearchEngineSearchResponse) {
        transactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
            val request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Search request was not found.") })
            if (request.status != ChartSearchRequestStatus.RUNNING) return@Consumer
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response))
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response))

            val failureWarning = failureWarning(response)
            val responseStatus = if (response.status == null) "unknown" else response.status
            val errorCode = publicErrorCode(responseStatus, failureWarning)
            val errorMessage = if (failureWarning == null)
                "Search engine returned status: " + responseStatus
            else
                failureMessage(failureWarning)
            val assistantMessage = request.assistantMessage
            request.markFailed(errorCode.name, errorMessage)
            val assistantContentJson = ChartSearchAssistantContent.failed(request, errorCode)
            assistantMessage!!.replaceContent("", assistantContentJson)
            updateThreadPreview(request.thread!!, assistantMessage, "")
            publishAfterCommit(request, assistantMessage, assistantContentJson)
        })
    }

    private fun publicErrorCode(
        responseStatus: String?,
        failureWarning: SearchEngineSearchResponse.Warning?
    ): ChartSearchErrorCode {
        val sourceCode = if (failureWarning == null) null else normalizeBlankToNull(failureWarning.code)
        return SearchEngineFailureCodeMapper.fromResponse(responseStatus, sourceCode)
    }

    private fun failureWarning(response: SearchEngineSearchResponse): SearchEngineSearchResponse.Warning? {
        if (response.warnings == null) return null
        var fallback: SearchEngineSearchResponse.Warning? = null
        for (index in response.warnings.indices.reversed()) {
            val warning = response.warnings.get(index)
            if (warning == null) continue
            val code = normalizeBlankToNull(warning.code)
            if (code != null && fallback == null) fallback = warning
            if (code != null && code.endsWith("_failed")) return warning
        }
        return fallback
    }

    private fun failureMessage(warning: SearchEngineSearchResponse.Warning): String? {
        val message = normalizeBlankToNull(warning.message)
        return if (message == null)
            "Search engine reported failure: " + warning.code
        else
            "Search engine reported %s: %s".format(warning.code, message)
    }

    private fun imageReference(request: ChartSearchRequest): JobImageReference {
        val fallbackFilename = filename(request)
        return ChartSearchAnalysisImageReference.Companion.fromJson(request.analysisImageJson, fallbackFilename)
            .map<JobImageReference>(Function { analysisImage: ChartSearchAnalysisImageReference ->
                JobImageReference(
                    analysisImage.filename,
                    analysisImage.storageProvider,
                    analysisImage.storageKey,
                    analysisImage.mimeType,
                    analysisImage.fileSizeBytes,
                    analysisImage
                )
            })
            .orElseGet(Supplier { displayImageReference(request, fallbackFilename) })
    }

    private fun displayImageReference(request: ChartSearchRequest, fallbackFilename: String?): JobImageReference {
        val attachment = request.getImageAttachment()
        return JobImageReference(
            fallbackFilename,
            attachment.storageProvider,
            attachment.storageKey,
            attachment.mimeType,
            attachment.fileSizeBytes,
            null
        )
    }

    private fun loadImage(reference: JobImageReference): JobImage {
        val content = attachmentStorage.load(
            reference.storageProvider!!,
            reference.storageKey!!,
            reference.mimeType,
            reference.fileSizeBytes
        )
        return JobImage(reference.filename, content)
    }

    private fun deleteAnalysisImage(searchRequestId: Long?, analysisImage: ChartSearchAnalysisImageReference?) {
        if (analysisImage == null) return
        try {
            analysisImage.delete(attachmentStorage)
            requiresNewTransactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
                searchRequestRepository.findByIdForUpdate(searchRequestId)
                    .ifPresent(Consumer { request: ChartSearchRequest -> request.markAnalysisImageDeleted(Instant.now()) })
            })
        } catch (exception: RuntimeException) {
            log.warn(
                "Failed to delete chart search analysis image. searchRequestId={}, storageProvider={}, storageKey={}",
                searchRequestId,
                analysisImage.storageProvider,
                analysisImage.storageKey,
                exception
            )
        }
    }

    private fun filename(request: ChartSearchRequest): String? {
        val originalFilename = request.getImageAttachment().originalFilename
        if (originalFilename != null && !originalFilename.isJavaBlank()) return originalFilename
        return "chart-search-%d.jpg".format(request.id)
    }

    private fun completeWithNeedsInput(
        searchRequestId: Long?,
        response: SearchEngineSearchResponse,
        missingFields: MutableList<String>? = response.missingFields
    ) {
        val replacementWarning = imageReplacementWarning(response)
        val normalizedMissingFields = ChartSearchClarificationContract.normalizeMissingFields(missingFields)
        transactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
            val request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Search request was not found.") })
            if (request.status != ChartSearchRequestStatus.RUNNING) {
                // A late rejection must still remove the image after execution recovery has ended the search.
                if (replacementWarning != null && request.status != ChartSearchRequestStatus.CANCELLED) {
                    request.getImageAttachment().requireImageReplacement()
                }
                return@Consumer
            }
            if (replacementWarning != null) {
                var diagnosticMessage = normalizeBlankToNull(replacementWarning.message)
                if (diagnosticMessage == null) diagnosticMessage = "Image replacement is required."
                request.requireImageReplacement(diagnosticMessage)
                val content = ChartSearchAssistantContent.needsInput(
                    request,
                    request.errorCode,
                    mutableListOf<String>("image"),
                    ChartSearchClarificationContract.warningCodes(
                        response.warnings,
                        ChartSearchClarificationContract.IMAGE_REPLACEMENT_REQUIRED
                    )
                )
                val assistantMessage = request.assistantMessage
                assistantMessage!!.replaceContent("", content)
                updateThreadPreview(request.thread!!, assistantMessage, "")
                publishAfterCommit(request, assistantMessage, content)
                return@Consumer
            }
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response))
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response))

            val errorCode = ChartSearchClarificationContract.SEARCH_NEEDS_INPUT
            request.markNeedsInput(errorCode, diagnosticMissingFieldsMessage(normalizedMissingFields))
            val assistantContentJson = ChartSearchAssistantContent.needsInput(
                request,
                errorCode,
                normalizedMissingFields,
                ChartSearchClarificationContract.warningCodes(
                    response.warnings,
                    ChartSearchClarificationContract.MISSING_CHART_METADATA
                )
            )
            val assistantMessage = request.assistantMessage
            assistantMessage!!.replaceContent("", assistantContentJson)
            updateThreadPreview(request.thread!!, assistantMessage, "")
            publishAfterCommit(request, assistantMessage, assistantContentJson)
        })
    }

    private fun diagnosticMissingFieldsMessage(missingFields: MutableList<String>?): String {
        if (missingFields == null || missingFields.isEmpty()) return "Missing chart metadata."
        return "Missing chart metadata: " + java.lang.String.join(", ", missingFields)
    }

    private fun imageReplacementWarning(response: SearchEngineSearchResponse): SearchEngineSearchResponse.Warning? {
        if (response.warnings == null) return null
        return response.warnings.stream()
            .filter { warning: SearchEngineSearchResponse.Warning? ->
                warning != null
                        && ChartSearchClarificationContract.IMAGE_REPLACEMENT_REQUIRED == warning.code
            }
            .findFirst()
            .orElse(null)
    }

    fun cleanupRejectedImage(searchRequestId: Long?) {
        try {
            requiresNewTransactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
                val request = searchRequestRepository.findByIdForUpdate(searchRequestId).orElse(null)
                if (request == null) return@Consumer
                val attachment = request.getImageAttachment()
                if (!attachment.isImageReplacementRequired || attachment.isContentDeleted) return@Consumer
                attachmentService.deleteStoredContent(attachment)
                attachment.markContentDeleted(Instant.now())
            })
        } catch (exception: RuntimeException) {
            log.warn("Failed to delete rejected chart image. searchRequestId={}", searchRequestId, exception)
        }
    }

    private fun normalizeBlankToNull(value: kotlin.String?): kotlin.String? {
        return if (value == null || value.isJavaBlank()) null else value
    }

    fun failIfActive(
        searchRequestId: Long?,
        errorCode: ChartSearchErrorCode,
        errorMessage: kotlin.String?
    ): Boolean {
        val failedSearch: FailedSearch? =
            requiresNewTransactionTemplate.execute<FailedSearch?>(TransactionCallback { status: TransactionStatus ->
                val request = searchRequestRepository.findByIdForUpdate(searchRequestId).orElse(null)
                if (request == null || !active(request.status)) return@TransactionCallback null
                val assistantMessage = request.assistantMessage
                request.markFailed(errorCode.name, errorMessage)
                val assistantContentJson = ChartSearchAssistantContent.failed(request, errorCode)
                assistantMessage!!.replaceContent("", assistantContentJson)
                updateThreadPreview(request.thread!!, assistantMessage, "")
                publishAfterCommit(request, assistantMessage, assistantContentJson)
                val analysisImage: ChartSearchAnalysisImageReference? =
                    ChartSearchAnalysisImageReference.Companion.fromJson(
                        request.analysisImageJson,
                        filename(request)
                    ).orElse(null)
                FailedSearch(analysisImage)
            })
        if (failedSearch == null) return false
        deleteAnalysisImage(searchRequestId, failedSearch.analysisImage)
        return true
    }

    fun cleanupAnalysisImage(searchRequestId: Long) {
        val analysisImage =
            transactionTemplate.execute<ChartSearchAnalysisImageReference?>(TransactionCallback { status: TransactionStatus ->
                searchRequestRepository.findById(searchRequestId)
                    .flatMap<ChartSearchAnalysisImageReference?>(Function { request: ChartSearchRequest ->
                        ChartSearchAnalysisImageReference.Companion.fromJson(
                            request.analysisImageJson,
                            filename(request)
                        )
                    })
                    .orElse(null)
            }
            )
        deleteAnalysisImage(searchRequestId, analysisImage)
    }

    private fun active(status: ChartSearchRequestStatus?): Boolean {
        return status == ChartSearchRequestStatus.PENDING || status == ChartSearchRequestStatus.RUNNING
    }

    private fun isRunning(searchRequestId: Long): Boolean {
        val running = transactionTemplate.execute<Boolean?>(TransactionCallback { status: TransactionStatus ->
            searchRequestRepository.findById(searchRequestId)
                .map<Boolean>(Function { request: ChartSearchRequest -> request.status == ChartSearchRequestStatus.RUNNING })
                .orElse(false)
        })
        return true == running
    }

    private fun isCancelled(searchRequestId: Long): Boolean {
        val cancelled = transactionTemplate.execute<Boolean?>(TransactionCallback { status: TransactionStatus ->
            searchRequestRepository.findById(searchRequestId)
                .map<Boolean>(Function { request: ChartSearchRequest -> request.status == ChartSearchRequestStatus.CANCELLED })
                .orElse(false)
        })
        return true == cancelled
    }

    private fun updateThreadPreview(thread: ChatThread, message: ChatMessage, preview: String?) {
        val threadId = requireNotNull(thread.id)
        // Lock before the conditional update so its snapshot includes messages committed while we waited.
        if (threadRepository.lockById(threadId) == null) return
        threadRepository.updateLatestMessagePreview(
            threadId, requireNotNull(message.id), preview, requireNotNull(message.createdAt),
            Instant.now(), ChatThreadStatus.DELETED
        )
    }

    private fun publishAfterCommit(
        request: ChartSearchRequest,
        assistantMessage: ChatMessage,
        assistantContentJson: MutableMap<kotlin.String, Any?>?
    ) {
        metrics.recordOutcomeAfterCommit(request)
        val event = ChartSearchStreamEvent(
            request.id,
            request.thread!!.id,
            request.userMessage!!.id,
            assistantMessage.id,
            request.status!!.name,
            request.stage!!.name,
            assistantContentJson,
            if (request.completedAt == null) null else request.completedAt!!.getEpochSecond()
        )
        val publish = Runnable {
            streamService.publish(
                request.userAccount!!.id,
                request.thread!!.id,
                event
            )
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            publish.run()
            return
        }
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() { publish.run() }
        })
    }

    @kotlin.jvm.JvmRecord
    private data class JobInput(
        val request: SearchEngineSearchRequest?,
        val imageReference: JobImageReference?
    ) {
        fun analysisImage(): ChartSearchAnalysisImageReference? { return imageReference!!.analysisImage }
    }

    @kotlin.jvm.JvmRecord
    private data class JobImageReference(
        val filename: kotlin.String?,
        val storageProvider: kotlin.String?,
        val storageKey: kotlin.String?,
        val mimeType: kotlin.String?,
        val fileSizeBytes: Long,
        val analysisImage: ChartSearchAnalysisImageReference?
    )

    @kotlin.jvm.JvmRecord
    private data class JobImage(
        val filename: kotlin.String?,
        val content: StoredChatAttachmentContent?
    )

    @kotlin.jvm.JvmRecord
    private data class FailedSearch(val analysisImage: ChartSearchAnalysisImageReference?)

    companion object { private val log: Logger = LoggerFactory.getLogger(ChartSearchJobService::class.java) }
}
