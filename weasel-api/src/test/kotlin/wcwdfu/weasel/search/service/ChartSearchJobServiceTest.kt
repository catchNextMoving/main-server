package wcwdfu.weasel.search.service

import java.util.LinkedHashMap
import java.util.Optional
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.search.domain.ChartSearchAssetScope
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope
import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import wcwdfu.weasel.search.domain.ChartSearchMode
import wcwdfu.weasel.search.domain.ChartSearchProductFormScope
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.domain.ChartSearchSourceChart
import wcwdfu.weasel.search.domain.ChartSearchSourceDateRange
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import wcwdfu.weasel.search.infra.ChartSearchResultSetRepository
import wcwdfu.weasel.search.infra.SearchEngineClient
import wcwdfu.weasel.search.infra.SearchEngineResultsRequest
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.core.io.ByteArrayResource
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.chat.domain.*
import wcwdfu.weasel.chat.infra.ChatAttachmentRepository
import wcwdfu.weasel.chat.infra.ChatThreadRepository
import wcwdfu.weasel.chat.service.ChatAttachmentService
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties
import wcwdfu.weasel.search.domain.*
import wcwdfu.weasel.search.infra.*
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.util.*
import java.util.function.Consumer

class ChartSearchJobServiceTest {
    private val searchRequestRepository: ChartSearchRequestRepository = Mockito.mock<ChartSearchRequestRepository>(
        ChartSearchRequestRepository::class.java
    )
    private val resultSetRepository: ChartSearchResultSetRepository = Mockito.mock<ChartSearchResultSetRepository>(
        ChartSearchResultSetRepository::class.java
    )
    private val threadRepository: ChatThreadRepository? =
        Mockito.mock<ChatThreadRepository>(ChatThreadRepository::class.java)
    private val streamService: ChartSearchStreamService? =
        Mockito.mock<ChartSearchStreamService>(ChartSearchStreamService::class.java)
    private val attachmentStorage: ChatAttachmentStorage =
        Mockito.mock<ChatAttachmentStorage>(ChatAttachmentStorage::class.java)
    private val searchEngineClient: SearchEngineClient =
        Mockito.mock<SearchEngineClient>(SearchEngineClient::class.java)
    private val executionIdentity = ChartSearchExecutionIdentity()
    private val executionProperties = ChartSearchExecutionProperties(120, 100)
    private val meters = SimpleMeterRegistry()

    private val service = ChartSearchJobService(
        searchRequestRepository,
        resultSetRepository,
        threadRepository!!,
        streamService!!,
        attachmentStorage,
        ChatAttachmentService(
            Mockito.mock<ChatAttachmentRepository>(ChatAttachmentRepository::class.java), attachmentStorage
        ),
        searchEngineClient,
        executionIdentity,
        executionProperties,
        ChartSearchMetrics(meters),
        TestTransactionManager()
    )

    @Test
    fun repeatedFailureAttemptsRecordOnlyOneCommittedOutcome() {
        val request = pendingRequestWithAnalysisImage()
        ReflectionTestUtils.setField(request, "createdAt", Instant.now().minusSeconds(3))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )
        Assertions.assertThat(service.failIfActive(100L, ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT, "Timed out"))
            .isTrue()
        Assertions.assertThat(service.failIfActive(100L, ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT, "Timed out"))
            .isFalse()
        Assertions.assertThat(meters.get("weasel.search.completion").tag("outcome", "FAILED").timer().count())
            .isEqualTo(1)
    }

    @Test
    fun startTransitionsAPendingRequestToRunning() {
        val request = pendingRequestWithAnalysisImage()
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )

        val started = service.start(100L)

        Assertions.assertThat(started).isTrue()
        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.RUNNING)
        Assertions.assertThat(request.startedAt).isNotNull()
        Assertions.assertThat(request.leaseExpiresAt).isAfter(request.startedAt)
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .containsEntry("status", "RUNNING")
            .containsEntry("stage", "ANALYZING_IMAGE")
    }

    @Test
    fun capacityFailureReleasesResourcesAndPublishesItsPublicCode() {
        val request = pendingRequestWithAnalysisImage()
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )

        val failed = service.failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_CAPACITY_EXCEEDED,
            "Chart search executor capacity is temporarily full."
        )

        Assertions.assertThat(failed).isTrue()
        Assertions.assertThat<ChartSearchRequestStatus?>(request.status).isEqualTo(ChartSearchRequestStatus.FAILED)
        Assertions.assertThat(request.errorCode).isEqualTo("SEARCH_CAPACITY_EXCEEDED")
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .containsEntry("status", "FAILED")
            .containsEntry("errorCode", "SEARCH_CAPACITY_EXCEEDED")
            .containsEntry("message", null)
            .doesNotContainKey("errorMessage")
        Assertions.assertThat(request.leaseExpiresAt).isNull()
        Assertions.assertThat<String?, Any?>(request.analysisImageJson).containsKey("deletedAt")
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg")
        val event =
            org.mockito.kotlin.argumentCaptor<ChartSearchStreamEvent>()
        Mockito.verify<ChartSearchStreamService>(streamService)
            .publish(org.mockito.kotlin.eq(1L), org.mockito.kotlin.eq(10L), event.capture())
        Assertions.assertThat(event.lastValue.status).isEqualTo("FAILED")
        Assertions.assertThat<String?, Any?>(event.lastValue.assistantContentJson)
            .containsEntry("errorCode", "SEARCH_CAPACITY_EXCEEDED")
    }

    @Test
    fun failIfActiveImmediatelyFailsARunningRequest() {
        val request = runningRequestWithAnalysisImage()
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )

        val failed = service.failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
            "Search engine request timed out."
        )

        Assertions.assertThat(failed).isTrue()
        Assertions.assertThat<ChartSearchRequestStatus?>(request.status).isEqualTo(ChartSearchRequestStatus.FAILED)
        Assertions.assertThat(request.errorCode).isEqualTo("SEARCH_ENGINE_TIMEOUT")
        Assertions.assertThat(request.leaseExpiresAt).isNull()
    }

    @Test
    fun needsInputDoesNotOccupyAnExecutionLease() {
        val request = runningRequestWithAnalysisImage()

        request.markNeedsInput("SEARCH_NEEDS_INPUT", "Missing chart metadata.")

        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.NEEDS_INPUT)
        Assertions.assertThat(request.leaseExpiresAt).isNull()
    }

    @Test
    fun rejectedImageStopsBeforeResultsAndDeletesAllImageVariants() {
        val request = prepareImageReplacement(false)

        service.completeWithSearchEngine(100L)

        assertImageReplacement(request)
        Mockito.verify<SearchEngineClient>(searchEngineClient, Mockito.never())
            .results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>())
        Mockito.verify<ChartSearchResultSetRepository>(resultSetRepository, Mockito.never())
            .save<ChartSearchResultSet>(org.mockito.kotlin.anyOrNull<ChartSearchResultSet>())
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "chat-attachments/test/display.jpg")
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "chat-attachments/test/preview.jpg")
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg")
        Assertions.assertThat(request.getImageAttachment().isContentDeleted).isTrue()
        Assertions.assertThat<String?, Any?>(request.analysisImageJson).containsKey("deletedAt")
        Assertions.assertThat(service.failIfActive(100L, ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT, "late timeout"))
            .isFalse()
        Assertions.assertThat(service.start(100L)).isFalse()
        Assertions.assertThat(meters.get("weasel.search.completion").tag("outcome", "NEEDS_INPUT").timer().count())
            .isEqualTo(1)
        val events =
            org.mockito.kotlin.argumentCaptor<ChartSearchStreamEvent>()
        Mockito.verify<ChartSearchStreamService>(streamService)
            .publish(org.mockito.kotlin.eq(1L), org.mockito.kotlin.eq(10L), events.capture())
        Assertions.assertThat<String?, Any?>(events.lastValue.assistantContentJson)
            .isEqualTo(request.assistantMessage!!.contentJson)
    }

    @Test
    fun imageReplacementFromResultsClearsThePreviousCheckpoint() {
        val request = prepareImageReplacement(true)

        service.completeWithSearchEngine(100L)

        assertImageReplacement(request)
        Assertions.assertThat<ChartSearchEffectiveOptions?>(request.effectiveSearchOptionsJson).isNull()
        Assertions.assertThat(request.effectiveSearchOptionsHash).isNull()
        Mockito.verify<ChartSearchResultSetRepository>(resultSetRepository, Mockito.never())
            .save<ChartSearchResultSet>(org.mockito.kotlin.anyOrNull<ChartSearchResultSet>())
    }

    @Test
    fun rejectedImageWithoutAnalysisVariantDeletesTheDisplayFallback() {
        val request = prepareImageReplacement(false)
        ReflectionTestUtils.setField(request, "analysisImageJson", null)

        service.completeWithSearchEngine(100L)

        assertImageReplacement(request)
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage)
            .load("LOCAL", "chat-attachments/test/display.jpg", "image/jpeg", 111L)
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "chat-attachments/test/display.jpg")
        Assertions.assertThat(request.getImageAttachment().isContentDeleted).isTrue()
    }

    @Test
    fun failedImageDeletionIsRetriedWithoutRetryingOrFailingTheSearch() {
        val request = prepareImageReplacement(false)
        Mockito.doThrow(IllegalStateException("storage unavailable")).doNothing()
            .`when`<ChatAttachmentStorage?>(attachmentStorage).delete("LOCAL", "chat-attachments/test/preview.jpg")

        service.completeWithSearchEngine(100L)

        assertImageReplacement(request)
        Assertions.assertThat(request.getImageAttachment().isContentDeleted).isFalse()
        Assertions.assertThat<String?, Any?>(request.analysisImageJson).containsKey("deletedAt")

        service.cleanupRejectedImage(100L)

        Assertions.assertThat(request.getImageAttachment().isContentDeleted).isTrue()
        assertImageReplacement(request)
        Mockito.verify<SearchEngineClient>(searchEngineClient, Mockito.never())
            .results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>())
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage, Mockito.times(2))
            .delete("LOCAL", "chat-attachments/test/preview.jpg")
    }

    @Test
    fun ordinaryClarificationKeepsTheDisplayImage() {
        val request = executeInputPatternFailure(
            "needs_clarification",
            SearchEngineSearchResponse.Warning("missing_chart_metadata", "Symbol is missing."),
            mutableListOf<String>("symbol", "interval", "assetClass", "asset_class")
        )

        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.NEEDS_INPUT)
        Assertions.assertThat(request.errorCode).isEqualTo("SEARCH_NEEDS_INPUT")
        Assertions.assertThat(request.errorMessage).isEqualTo(
            "Missing chart metadata: symbol, timeframe, asset_class"
        )
        Assertions.assertThat(request.assistantMessage!!.content).isEmpty()
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .containsEntry("message", null)
            .containsEntry("errorCode", "SEARCH_NEEDS_INPUT")
            .containsEntry("missingFields", mutableListOf<String>("symbol", "timeframe", "asset_class"))
            .containsEntry(
                "warnings",
                java.util.List.of<MutableMap<String, String>?>(java.util.Map.of<String, String>("code", "missing_chart_metadata"))
            )
            .doesNotContainKey("errorMessage")
        val event =
            org.mockito.kotlin.argumentCaptor<ChartSearchStreamEvent>()
        Mockito.verify<ChartSearchStreamService>(streamService)
            .publish(org.mockito.kotlin.eq(1L), org.mockito.kotlin.eq(10L), event.capture())
        Assertions.assertThat<String?, Any?>(event.lastValue.assistantContentJson)
            .isEqualTo(request.assistantMessage!!.contentJson)
        Assertions.assertThat(request.getImageAttachment().isImageReplacementRequired).isFalse()
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage, Mockito.never())
            .delete("LOCAL", "chat-attachments/test/display.jpg")
        Mockito.verify<SearchEngineClient>(searchEngineClient, Mockito.never())
            .results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>())
    }

    @Test
    fun lateImageRejectionStillDeletesFilesAfterTimeoutRecovery() {
        val request = prepareImageReplacement(false)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<StoredChatAttachmentContent>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            request.markFailed("SEARCH_ENGINE_TIMEOUT", "Execution lease expired.")
            inputPatternFailureResponse(
                "needs_clarification", java.util.List.of<SearchEngineSearchResponse.Warning>(
                    SearchEngineSearchResponse.Warning("image_replacement_required", IMAGE_REPLACEMENT_MESSAGE)
                )
            )
        })

        service.completeWithSearchEngine(100L)

        Assertions.assertThat<ChartSearchRequestStatus?>(request.status).isEqualTo(ChartSearchRequestStatus.FAILED)
        Assertions.assertThat(request.errorCode).isEqualTo("SEARCH_ENGINE_TIMEOUT")
        Assertions.assertThat(request.getImageAttachment().isImageReplacementRequired).isTrue()
        Assertions.assertThat(request.getImageAttachment().isContentDeleted).isTrue()
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "chat-attachments/test/display.jpg")
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "chat-attachments/test/preview.jpg")
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg")
        Mockito.verify<SearchEngineClient>(searchEngineClient, Mockito.never())
            .results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>())
    }

    private fun prepareImageReplacement(fromResults: Boolean): ChartSearchRequest {
        Mockito.`when`(attachmentStorage.load(org.mockito.kotlin.any(), org.mockito.kotlin.any(), org.mockito.kotlin.anyOrNull(), org.mockito.kotlin.anyOrNull())).thenReturn(
            StoredChatAttachmentContent(ByteArrayResource(byteArrayOf(1, 2, 3)), "image/jpeg", 3L)
        )
        val request = runningRequestWithAnalysisImage()
        ReflectionTestUtils.setField(request, "createdAt", Instant.now().minusSeconds(1))
        ReflectionTestUtils.setField(
            request.getImageAttachment(),
            "metadataJson",
            java.util.Map.of<String?, MutableMap<String, MutableMap<String, String>>?>(
                "variants", java.util.Map.of<String?, MutableMap<String, String>?>(
                    "display", java.util.Map.of<String, String>("storageKey", "chat-attachments/test/display.jpg"),
                    "preview", java.util.Map.of<String, String>("storageKey", "chat-attachments/test/preview.jpg")
                )
            )
        )
        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )
        val response: SearchEngineSearchResponse? = JsonMapper.builder().build().readValue<SearchEngineSearchResponse?>(
            """{
  "status": "needs_clarification",
  "warnings": [{
    "code": "image_replacement_required",
    "message": "차트정보를 인식할 수 없습니다. 다른 이미지를 첨부해 주세요."
  }],
  "missing_fields": ["image"]
}""", SearchEngineSearchResponse::class.java
        )
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<StoredChatAttachmentContent>()
            )
        )
            .thenReturn(if (fromResults) inputPatternResponse() else response)
        if (fromResults) org.mockito.kotlin.whenever(searchEngineClient.results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>()))
            .thenReturn(response)
        return request
    }

    private fun assertImageReplacement(request: ChartSearchRequest) {
        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.NEEDS_INPUT)
        Assertions.assertThat(request.stage!!.name).isEqualTo("ANALYZING_IMAGE")
        Assertions.assertThat(request.errorCode).isEqualTo("IMAGE_REPLACEMENT_REQUIRED")
        Assertions.assertThat(request.errorMessage).isEqualTo(IMAGE_REPLACEMENT_MESSAGE)
        Assertions.assertThat(request.completedAt).isNotNull()
        Assertions.assertThat(request.leaseExpiresAt).isNull()
        Assertions.assertThat<ChartSearchInputPattern?>(request.inputPatternJson).isNull()
        Assertions.assertThat<String?, Any?>(request.searchContextJson).isNull()
        Assertions.assertThat(request.getImageAttachment().isImageReplacementRequired).isTrue()
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .containsEntry("status", "NEEDS_INPUT")
            .containsEntry("errorCode", "IMAGE_REPLACEMENT_REQUIRED")
            .containsEntry("message", null)
            .containsEntry("missingFields", mutableListOf<String>("image"))
            .containsEntry(
                "warnings",
                java.util.List.of<MutableMap<String, String>?>(java.util.Map.of<String, String>("code", "image_replacement_required"))
            )
            .containsEntry("inputPattern", null)
            .containsEntry("resultSet", null)
            .doesNotContainKey("errorMessage")
        Assertions.assertThat(request.assistantMessage!!.content).isEmpty()
    }

    @ParameterizedTest
    @CsvSource("jpg,image/jpeg", "png,image/png")
    fun completeWithSearchEngineShouldUseAnalysisImageAndMarkItDeleted(extension: String, mimeType: String?) {
        val request = runningRequestWithAnalysisImage()
        val filename = "analysis." + extension
        val storageKey = "analysis-images/test/" + filename
        val reference: MutableMap<String, Any?> = LinkedHashMap<String, Any?>(request.analysisImageJson)
        reference.put("filename", filename)
        reference.put("storageKey", storageKey)
        reference.put("mimeType", mimeType)
        request.attachAnalysisImage(reference)
        val analysisContent = StoredChatAttachmentContent(
            ByteArrayResource(byteArrayOf(1, 2, 3)),
            mimeType,
            3L
        )

        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )
        org.mockito.kotlin.whenever(attachmentStorage.load("LOCAL", storageKey, mimeType, 3L))
            .thenReturn(analysisContent)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.eq(filename),
                org.mockito.kotlin.same<StoredChatAttachmentContent>(analysisContent)
            )
        )
            .thenReturn(inputPatternResponse())
        org.mockito.kotlin.whenever(searchEngineClient.results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>()))
            .thenReturn(resultsResponse())
        org.mockito.kotlin.whenever(resultSetRepository.findBySearchRequestId(100L)).thenReturn(
            Optional.empty<ChartSearchResultSet>()
        )

        service.completeWithSearchEngine(100L)

        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).load("LOCAL", storageKey, mimeType, 3L)
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage, Mockito.never()).load(
            org.mockito.kotlin.eq("LOCAL"),
            org.mockito.kotlin.eq("chat-attachments/test/display.jpg"),
            org.mockito.kotlin.eq("image/jpeg"),
            org.mockito.kotlin.eq(111L)
        )
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", storageKey)
        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.SUCCEEDED)
        Assertions.assertThat<String?, Any?>(request.analysisImageJson).containsKey("deletedAt")
        Assertions.assertThat(request.inputPatternJson!!.extractionMethod)
            .isEqualTo("database_with_image_tail")
        Assertions.assertThat<String?, Any?>(request.searchContextJson)
            .containsEntry("querySource", "db_ohlcv_with_image_tail")
            .containsEntry("contextSchemaVersion", "search-context-v1")
            .containsEntry("effectiveSearchOptionsHash", "effective-options-hash")
        Assertions.assertThat<ChartSearchEffectiveOptions?>(request.effectiveSearchOptionsJson)
            .isEqualTo(effectiveSearchOptions())
        Assertions.assertThat(request.effectiveSearchOptionsHash).isEqualTo("effective-options-hash")
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .extractingByKey("inputPattern")
            .isInstanceOfSatisfying<ChartSearchInputPattern?>(
                ChartSearchInputPattern::class.java,
                Consumer { pattern: ChartSearchInputPattern ->
                    Assertions.assertThat(pattern.extractionMethod).isEqualTo("database_with_image_tail")
                }
            )

        val resultsRequestCaptor =
            org.mockito.kotlin.argumentCaptor<SearchEngineResultsRequest>()
        Mockito.verify<SearchEngineClient>(searchEngineClient).results(resultsRequestCaptor.capture())
        Assertions.assertThat(resultsRequestCaptor.lastValue.inputPattern!!.extractionMethod)
            .isEqualTo("database_with_image_tail")
        Assertions.assertThat<String?, Any?>(resultsRequestCaptor.lastValue.searchContext)
            .containsEntry("querySource", "db_ohlcv_with_image_tail")
        Assertions.assertThat<ChartSearchEffectiveOptions?>(resultsRequestCaptor.lastValue.searchOptions)
            .isEqualTo(effectiveSearchOptions())

        val eventCaptor =
            org.mockito.kotlin.argumentCaptor<ChartSearchStreamEvent>()
        Mockito.verify<ChartSearchStreamService>(streamService, Mockito.atLeastOnce())
            .publish(org.mockito.kotlin.eq(1L), org.mockito.kotlin.eq(10L), eventCaptor.capture())
        Assertions.assertThat<ChartSearchStreamEvent?>(eventCaptor.allValues)
            .anySatisfy(ThrowingConsumer { event: ChartSearchStreamEvent ->
                Assertions.assertThat<String?, Any?>(event.assistantContentJson)
                    .extractingByKey("inputPattern")
                    .isInstanceOfSatisfying<ChartSearchInputPattern?>(
                        ChartSearchInputPattern::class.java,
                        Consumer { pattern: ChartSearchInputPattern ->
                            Assertions.assertThat(pattern.extractionMethod).isEqualTo("database_with_image_tail")
                        }
                    )
            })
    }

    @Test
    fun cancellationAfterInputPatternStopsBeforeResultsAndPreservesCancelledState() {
        val request = runningRequestWithAnalysisImage()
        val analysisContent = StoredChatAttachmentContent(
            ByteArrayResource(byteArrayOf(1, 2, 3)),
            "image/jpeg",
            3L
        )
        val cancelledAt = Instant.parse("2026-01-01T00:04:00Z")
        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(
            attachmentStorage.load(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "image/jpeg",
                3L
            )
        )
            .thenReturn(analysisContent)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.eq("analysis.jpg"),
                org.mockito.kotlin.same<StoredChatAttachmentContent>(analysisContent)
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                request.markCancelled("SEARCH_SESSION_DELETED", "Search session was deleted.", cancelledAt)
                inputPatternResponse()
            })

        service.completeWithSearchEngine(100L)

        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.CANCELLED)
        Assertions.assertThat(request.completedAt).isEqualTo(cancelledAt)
        Assertions.assertThat(request.executionOwner).isNull()
        Assertions.assertThat(request.leaseExpiresAt).isNull()
        Mockito.verify<SearchEngineClient>(searchEngineClient, Mockito.never())
            .results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>())
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg")
    }

    @Test
    fun marketSymbolLookupFailurePersistsAndPublishesSearchEngineUnavailableWithoutExposingDiagnostics() {
        val request = runningRequestWithAnalysisImage()
        val analysisContent = StoredChatAttachmentContent(
            ByteArrayResource(byteArrayOf(1, 2, 3)),
            "image/jpeg",
            3L
        )

        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )
        org.mockito.kotlin.whenever(
            attachmentStorage.load(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "image/jpeg",
                3L
            )
        )
            .thenReturn(analysisContent)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.eq("analysis.jpg"),
                org.mockito.kotlin.same<StoredChatAttachmentContent>(analysisContent)
            )
        )
            .thenReturn(
                failedInputPatternResponse(
                    java.util.List.of<SearchEngineSearchResponse.Warning>(
                        SearchEngineSearchResponse.Warning("low_image_quality", "Image quality is low."),
                        SearchEngineSearchResponse.Warning(
                            "market_symbol_lookup_failed",
                            "Market symbol repository connection was closed."
                        )
                    )
                )
            )

        service.completeWithSearchEngine(100L)

        Assertions.assertThat<ChartSearchRequestStatus?>(request.status).isEqualTo(ChartSearchRequestStatus.FAILED)
        Assertions.assertThat(request.errorCode).isEqualTo("SEARCH_ENGINE_UNAVAILABLE")
        Assertions.assertThat(request.errorMessage).isEqualTo(
            "Search engine reported market_symbol_lookup_failed: Market symbol repository connection was closed."
        )
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .containsEntry("errorCode", "SEARCH_ENGINE_UNAVAILABLE")
            .containsEntry("message", null)
            .doesNotContainKey("errorMessage")
        Assertions.assertThat(request.assistantMessage!!.content).isEmpty()
        val eventCaptor =
            org.mockito.kotlin.argumentCaptor<ChartSearchStreamEvent>()
        Mockito.verify<ChartSearchStreamService>(streamService)
            .publish(org.mockito.kotlin.anyOrNull<Long>(), org.mockito.kotlin.anyOrNull<Long>(), eventCaptor.capture())
        Assertions.assertThat(eventCaptor.lastValue.status).isEqualTo("FAILED")
        Assertions.assertThat<String?, Any?>(eventCaptor.lastValue.assistantContentJson)
            .containsEntry("errorCode", "SEARCH_ENGINE_UNAVAILABLE")
            .doesNotContainKey("errorMessage")
        Mockito.verify<SearchEngineClient>(searchEngineClient, Mockito.never())
            .results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>())
    }

    @Test
    fun failedResponseWithoutStructuredFailureUsesTheExistingStatusFallback() {
        val request = runningRequestWithAnalysisImage()
        val analysisContent = StoredChatAttachmentContent(
            ByteArrayResource(byteArrayOf(1, 2, 3)),
            "image/jpeg",
            3L
        )

        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )
        org.mockito.kotlin.whenever(
            attachmentStorage.load(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "image/jpeg",
                3L
            )
        )
            .thenReturn(analysisContent)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.eq("analysis.jpg"),
                org.mockito.kotlin.same<StoredChatAttachmentContent>(analysisContent)
            )
        )
            .thenReturn(failedInputPatternResponse(mutableListOf<SearchEngineSearchResponse.Warning>()))

        service.completeWithSearchEngine(100L)

        Assertions.assertThat(request.errorCode).isEqualTo("UNKNOWN_SEARCH_ERROR")
        Assertions.assertThat(request.errorMessage).isEqualTo("Search engine returned status: failed")
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .containsEntry("errorCode", "UNKNOWN_SEARCH_ERROR")
            .containsEntry("message", null)
            .doesNotContainKey("errorMessage")
    }

    @Test
    fun nullWarningElementsPreserveFailedSearchAndImageCleanup() {
        val request = runningRequestWithAnalysisImage()
        val response = JsonMapper.builder().findAndAddModules().build().readValue(
            """{"status":"failed","request_id":"100","warnings":[null,{"code":"metadata_extraction_failed","message":"Provider failed"},null]}""",
            SearchEngineSearchResponse::class.java
        )
        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request))
        org.mockito.kotlin.whenever(attachmentStorage.load(
            "LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L
        )).thenReturn(StoredChatAttachmentContent(ByteArrayResource(byteArrayOf(1, 2, 3)), "image/jpeg", 3L))
        org.mockito.kotlin.whenever(searchEngineClient.inputPattern(
            org.mockito.kotlin.any(), org.mockito.kotlin.any(), org.mockito.kotlin.any()
        )).thenReturn(response)

        service.completeWithSearchEngine(100L)

        Assertions.assertThat(request.status).isEqualTo(ChartSearchRequestStatus.FAILED)
        Assertions.assertThat(request.errorCode).isEqualTo("IMAGE_ANALYSIS_FAILED")
        Assertions.assertThat(request.assistantMessage!!.contentJson!!["errorCode"]).isEqualTo("IMAGE_ANALYSIS_FAILED")
        Assertions.assertThat(request.analysisImageJson!!["deletedAt"]).isNotNull()
        Mockito.verify(searchEngineClient, Mockito.never()).results(org.mockito.kotlin.any())
    }

    @Test
    fun metadataExtractionFailureUsesTheImageAnalysisPublicCode() {
        val request = executeInputPatternFailure(
            "failed",
            SearchEngineSearchResponse.Warning(
                "metadata_extraction_failed",
                "Metadata provider failed."
            )
        )

        Assertions.assertThat(request.errorCode).isEqualTo("IMAGE_ANALYSIS_FAILED")
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .containsEntry("errorCode", "IMAGE_ANALYSIS_FAILED")
            .doesNotContainKey("errorMessage")
    }

    @Test
    fun candleExtractionFailureUsesThePatternExtractionPublicCode() {
        val request = executeInputPatternFailure(
            "failed",
            SearchEngineSearchResponse.Warning(
                "image_candle_extraction_failed",
                "No usable chart pattern was extracted."
            )
        )

        Assertions.assertThat(request.errorCode).isEqualTo("PATTERN_EXTRACTION_FAILED")
    }

    @Test
    fun invalidSearchEngineResponseUsesTheInvalidRequestPublicCode() {
        val request = executeInputPatternFailure(
            "invalid_request",
            SearchEngineSearchResponse.Warning(
                "invalid_search_option",
                "Unsupported search option."
            )
        )

        Assertions.assertThat(request.errorCode).isEqualTo("INVALID_REQUEST")
    }

    @Test
    fun unknownSearchEngineFailureKeepsTheUnknownPublicCode() {
        val request = executeInputPatternFailure(
            "failed",
            SearchEngineSearchResponse.Warning(
                "completely_unknown_failure",
                "A new internal failure occurred."
            )
        )

        Assertions.assertThat(request.errorCode).isEqualTo("UNKNOWN_SEARCH_ERROR")
        Assertions.assertThat(request.errorMessage)
            .contains("completely_unknown_failure")
            .contains("A new internal failure occurred.")
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .containsEntry("errorCode", "UNKNOWN_SEARCH_ERROR")
            .doesNotContainKey("errorMessage")
    }

    @Test
    fun mismatchedEffectiveOptionsHashShouldStopBeforeResults() {
        val request = runningRequestWithAnalysisImage()
        val analysisContent = StoredChatAttachmentContent(
            ByteArrayResource(byteArrayOf(1, 2, 3)),
            "image/jpeg",
            3L
        )
        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(
            attachmentStorage.load(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "image/jpeg",
                3L
            )
        )
            .thenReturn(analysisContent)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.eq("analysis.jpg"),
                org.mockito.kotlin.same<StoredChatAttachmentContent>(analysisContent)
            )
        )
            .thenReturn(inputPatternResponse("different-context-hash"))

        Assertions.assertThatThrownBy(ThrowingCallable { service.completeWithSearchEngine(100L) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("does not match search context")
        Mockito.verify<SearchEngineClient>(searchEngineClient, Mockito.never())
            .results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>())
        Mockito.verify<ChatAttachmentStorage>(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg")
    }

    @Test
    fun imageExtractedStockWithoutSourceSymbolContinuesToResultsAndPreservesSourceChart() {
        val request = runningRequestWithAnalysisImage()
        val analysisContent = StoredChatAttachmentContent(
            ByteArrayResource(byteArrayOf(1, 2, 3)),
            "image/jpeg",
            3L
        )

        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )
        org.mockito.kotlin.whenever(
            attachmentStorage.load(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "image/jpeg",
                3L
            )
        )
            .thenReturn(analysisContent)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.eq("analysis.jpg"),
                org.mockito.kotlin.same<StoredChatAttachmentContent>(analysisContent)
            )
        )
            .thenReturn(stockInputPatternResponse())
        org.mockito.kotlin.whenever(searchEngineClient.results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>()))
            .thenReturn(cashResultsResponse())
        org.mockito.kotlin.whenever(resultSetRepository.findBySearchRequestId(100L)).thenReturn(
            Optional.empty<ChartSearchResultSet>()
        )

        service.completeWithSearchEngine(100L)

        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.SUCCEEDED)
        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isNotEqualTo(ChartSearchRequestStatus.NEEDS_INPUT)
        Assertions.assertThat<ChartSearchInputPattern?>(request.inputPatternJson)
            .extracting(ChartSearchInputPattern::symbol, ChartSearchInputPattern::timeframe)
            .containsOnlyNulls()
        Assertions.assertThat<ChartSearchSourceChart?>(request.inputPatternJson!!.sourceChart)
            .isEqualTo(sourceChart())
        Assertions.assertThat<ChartSearchInputPattern?>(request.inputPatternJson)
            .extracting(
                ChartSearchInputPattern::assetClass,
                ChartSearchInputPattern::instrumentType,
                ChartSearchInputPattern::productForm
            )
            .containsExactly("equity", "common_stock", "cash")
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .extractingByKey("inputPattern")
            .isInstanceOfSatisfying<ChartSearchInputPattern?>(
                ChartSearchInputPattern::class.java,
                Consumer { pattern: ChartSearchInputPattern ->
                    Assertions.assertThat<ChartSearchSourceChart?>(pattern.sourceChart).isEqualTo(sourceChart())
                }
            )

        val resultsRequestCaptor =
            org.mockito.kotlin.argumentCaptor<SearchEngineResultsRequest>()
        Mockito.verify<SearchEngineClient>(searchEngineClient).results(resultsRequestCaptor.capture())
        val resultsRequest = resultsRequestCaptor.lastValue
        Assertions.assertThat<ChartSearchSourceChart?>(resultsRequest.inputPattern!!.sourceChart).isEqualTo(sourceChart())
        Assertions.assertThat<ChartSearchInputPattern?>(resultsRequest.inputPattern)
            .extracting(ChartSearchInputPattern::symbol, ChartSearchInputPattern::timeframe)
            .containsOnlyNulls()
        Assertions.assertThat<String?, Any?>(resultsRequest.searchContext)
            .containsEntry("querySource", "image_extracted")
            .containsEntry("sourceChart", sourceChartContext())
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .extractingByKey("resultSet")
            .isInstanceOfSatisfying<MutableMap<*, *>?>(
                MutableMap::class.java,
                Consumer { resultSet: MutableMap<*, *>? ->
                    val result = (resultSet!!.get("results") as MutableList<*>).get(0) as MutableMap<*, *>
                    val candidateListing = result.get("candidateListing") as MutableMap<*, *>
                    Assertions.assertThat(candidateListing.get("listingId")).isEqualTo("binance-spot-btcusdt")
                    Assertions.assertThat(candidateListing.get("productForm")).isEqualTo("cash")
                    Assertions.assertThat(result.containsKey("market")).isFalse()
                })
    }

    @Test
    fun allAnyScopesAllowMissingSourceClassificationMetadata() {
        val request = runningRequestWithAnalysisImage()
        val analysisContent = StoredChatAttachmentContent(
            ByteArrayResource(byteArrayOf(1, 2, 3)),
            "image/jpeg",
            3L
        )

        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )
        org.mockito.kotlin.whenever(
            attachmentStorage.load(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "image/jpeg",
                3L
            )
        )
            .thenReturn(analysisContent)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.eq("analysis.jpg"),
                org.mockito.kotlin.same<StoredChatAttachmentContent>(analysisContent)
            )
        )
            .thenReturn(missingClassificationInputPatternResponse())
        org.mockito.kotlin.whenever(searchEngineClient.results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>()))
            .thenReturn(resultsResponse())
        org.mockito.kotlin.whenever(resultSetRepository.findBySearchRequestId(100L)).thenReturn(
            Optional.empty<ChartSearchResultSet>()
        )

        service.completeWithSearchEngine(100L)

        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.SUCCEEDED)
        Assertions.assertThat<ChartSearchInputPattern?>(request.inputPatternJson)
            .extracting(
                ChartSearchInputPattern::assetClass,
                ChartSearchInputPattern::instrumentType,
                ChartSearchInputPattern::productForm,
                ChartSearchInputPattern::symbol,
                ChartSearchInputPattern::timeframe
            )
            .containsOnlyNulls()
        Mockito.verify<SearchEngineClient>(searchEngineClient)
            .results(org.mockito.kotlin.any<SearchEngineResultsRequest>())
    }

    @Test
    fun sameClassificationScopesRequireTheirSourceMetadata() {
        val request = runningRequestWithAnalysisImage()
        ReflectionTestUtils.setField(request, "assetScope", ChartSearchAssetScope.SAME_ASSET_CLASS)
        ReflectionTestUtils.setField(
            request,
            "instrumentTypeScope",
            ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE
        )
        ReflectionTestUtils.setField(
            request,
            "productFormScope",
            ChartSearchProductFormScope.SAME_PRODUCT_FORM
        )
        val analysisContent = StoredChatAttachmentContent(
            ByteArrayResource(byteArrayOf(1, 2, 3)),
            "image/jpeg",
            3L
        )

        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )
        org.mockito.kotlin.whenever(
            attachmentStorage.load(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "image/jpeg",
                3L
            )
        )
            .thenReturn(analysisContent)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.eq("analysis.jpg"),
                org.mockito.kotlin.same<StoredChatAttachmentContent>(analysisContent)
            )
        )
            .thenReturn(missingClassificationInputPatternResponse())

        service.completeWithSearchEngine(100L)

        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.NEEDS_INPUT)
        Assertions.assertThat(request.errorCode).isEqualTo("SEARCH_NEEDS_INPUT")
        Assertions.assertThat(request.errorMessage).contains("asset_class", "instrument_type", "product_form")
        Assertions.assertThat<String?, Any?>(request.assistantMessage!!.contentJson)
            .containsEntry("missingFields", mutableListOf<String>("asset_class", "instrument_type", "product_form"))
            .containsEntry(
                "warnings",
                java.util.List.of<MutableMap<String, String>?>(java.util.Map.of<String, String>("code", "missing_chart_metadata"))
            )
        Mockito.verify<SearchEngineClient>(searchEngineClient, Mockito.never())
            .results(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>())
    }

    private fun runningRequestWithAnalysisImage(): ChartSearchRequest {
        val request = pendingRequestWithAnalysisImage()
        val startedAt = Instant.parse("2026-01-01T00:03:00Z")
        request.markRunning(
            executionIdentity.ownerId(),
            startedAt,
            executionProperties.leaseExpiresAt(startedAt)
        )
        return request
    }

    private fun pendingRequestWithAnalysisImage(): ChartSearchRequest {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "user",
            "User",
            null,
            Instant.parse("2026-01-01T00:00:00Z")
        )
        ReflectionTestUtils.setField(user, "id", 1L)

        val thread = ChatThread(user, "Chart search")
        ReflectionTestUtils.setField(thread, "id", 10L)

        val userMessage = ChatMessage(
            thread,
            user,
            ChatMessageRole.USER,
            "find similar",
            java.util.Map.of<String, Any?>()
        )
        ReflectionTestUtils.setField(userMessage, "id", 20L)
        ReflectionTestUtils.setField(userMessage, "createdAt", Instant.parse("2026-01-01T00:01:00Z"))

        val assistantMessage = ChatMessage(
            thread,
            null,
            ChatMessageRole.ASSISTANT,
            "Searching similar historical chart windows.",
            java.util.Map.of<String, Any?>()
        )
        ReflectionTestUtils.setField(assistantMessage, "id", 21L)
        ReflectionTestUtils.setField(assistantMessage, "createdAt", Instant.parse("2026-01-01T00:02:00Z"))

        val attachment = ChatAttachment(
            userMessage,
            ChatAttachmentType.IMAGE,
            "LOCAL",
            "chat-attachments/test/display.jpg",
            "display.jpg",
            "image/jpeg",
            111L,
            640,
            360,
            "display-sha256",
            java.util.Map.of<String, Any?>()
        )
        ReflectionTestUtils.setField(attachment, "id", 30L)

        val request = ChartSearchRequest(
            user, AccountTier.FREE,
            thread,
            userMessage,
            attachment,
            ChartSearchMode.IMAGE_ONLY,
            null,
            ChartSearchAssetScope.ANY_ASSET_CLASS,
            ChartSearchInstrumentTypeScope.ANY,
            ChartSearchTimeframeMode.ANY_TIMEFRAME,
            null,
            ChartSearchSymbolMode.ANY_SYMBOL,
            null,
            null,
            1500,
            0,
            java.util.Map.of<String, Any?>("searchProfile", "fixed_window")
        )
        ReflectionTestUtils.setField(request, "id", 100L)
        request.attachAssistantMessage(assistantMessage)
        request.attachAnalysisImage(
            java.util.Map.of<String, Any?>(
                "storageProvider", "LOCAL",
                "storageKey", "analysis-images/test/analysis.jpg",
                "filename", "analysis.jpg",
                "mimeType", "image/jpeg",
                "fileSizeBytes", 3L,
                "width", 640,
                "height", 360,
                "sha256", "analysis-sha256"
            )
        )
        val reservedAt = Instant.parse("2026-01-01T00:02:30Z")
        request.reserveExecution(executionIdentity.ownerId(), executionProperties.leaseExpiresAt(reservedAt))
        return request
    }

    private fun failedInputPatternResponse(
        warnings: MutableList<SearchEngineSearchResponse.Warning>?
    ): SearchEngineSearchResponse { return inputPatternFailureResponse("failed", warnings) }

    private fun executeInputPatternFailure(
        status: String?,
        warning: SearchEngineSearchResponse.Warning,
        missingFields: MutableList<String>? = mutableListOf<String>()
    ): ChartSearchRequest {
        val request = runningRequestWithAnalysisImage()
        val analysisContent = StoredChatAttachmentContent(
            ByteArrayResource(byteArrayOf(1, 2, 3)),
            "image/jpeg",
            3L
        )
        org.mockito.kotlin.whenever(searchRequestRepository.findById(100L))
            .thenReturn(Optional.of<ChartSearchRequest>(request))
        org.mockito.kotlin.whenever(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(
            Optional.of<ChartSearchRequest>(request)
        )
        org.mockito.kotlin.whenever(
            attachmentStorage.load(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "image/jpeg",
                3L
            )
        )
            .thenReturn(analysisContent)
        org.mockito.kotlin.whenever(
            searchEngineClient.inputPattern(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.eq("analysis.jpg"),
                org.mockito.kotlin.same<StoredChatAttachmentContent>(analysisContent)
            )
        )
            .thenReturn(
                inputPatternFailureResponse(
                    status,
                    java.util.List.of<SearchEngineSearchResponse.Warning>(warning),
                    missingFields
                )
            )

        service.completeWithSearchEngine(100L)
        return request
    }

    private fun inputPatternFailureResponse(
        status: String?,
        warnings: MutableList<SearchEngineSearchResponse.Warning>?,
        missingFields: MutableList<String>? = mutableListOf<String>()
    ): SearchEngineSearchResponse {
        return SearchEngineSearchResponse(
            status,
            "100",
            "fixed_window",
            null,
            null,
            null,
            null,
            null,
            null,
            warnings,
            missingFields,
            mutableListOf<SearchEngineSearchResponse.Result>()
        )
    }

    private fun inputPatternResponse(contextHash: String = "effective-options-hash"): SearchEngineSearchResponse {
        return SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "db_ohlcv_with_image_tail",
            inputPattern(),
            null,
            java.util.Map.of<String, Any?>(
                "featureVersion", "chart-window-v1",
                "contextSchemaVersion", "search-context-v1",
                "effectiveSearchOptionsHash", contextHash,
                "querySource", "db_ohlcv_with_image_tail"
            ),
            effectiveSearchOptions(),
            "effective-options-hash",
            null,
            null,
            mutableListOf<SearchEngineSearchResponse.Warning>(),
            mutableListOf<String>(),
            mutableListOf<SearchEngineSearchResponse.Result>()
        )
    }

    private fun stockInputPatternResponse(): SearchEngineSearchResponse {
        return SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            ChartSearchInputPattern(
                "equity",
                null,
                null,
                "KRX",
                null,
                "common_stock",
                "cash",
                null,
                48,
                0.9,
                "image_fallback",
                java.util.List.of<Any>(java.util.Map.of("x", 0, "y", 0.22)),
                sourceChart()
            ),
            null,
            java.util.Map.of<String, Any?>(
                "querySource", "image_extracted",
                "sourceChart", sourceChartContext()
            ),
            SearchEngineSearchResponse.Query(
                null,
                null,
                null,
                null,
                48,
                "fixed_window",
                48,
                null,
                null,
                "l2",
                "chart-window-v1"
            ),
            null,
            mutableListOf<SearchEngineSearchResponse.Warning>(),
            mutableListOf<String>(),
            mutableListOf<SearchEngineSearchResponse.Result>()
        )
    }

    private fun missingClassificationInputPatternResponse(): SearchEngineSearchResponse {
        return SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            ChartSearchInputPattern(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                48,
                0.8,
                "image_fallback",
                java.util.List.of<Any>(java.util.Map.of("x", 0, "y", 0.22)),
                null
            ),
            null,
            java.util.Map.of<String, Any?>(
                "querySource", "image_extracted",
                "featureVersion", "chart-window-v1"
            ),
            SearchEngineSearchResponse.Query(
                null,
                null,
                null,
                null,
                48,
                "fixed_window",
                48,
                null,
                null,
                "l2",
                "chart-window-v1"
            ),
            null,
            mutableListOf<SearchEngineSearchResponse.Warning>(),
            mutableListOf<String>(),
            mutableListOf<SearchEngineSearchResponse.Result>()
        )
    }

    private fun resultsResponse(): SearchEngineSearchResponse {
        return SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            null,
            java.util.Map.of<String, Any?>("status", "succeeded", "resultCount", 0, "results", mutableListOf<Any>()),
            null,
            null,
            null,
            mutableListOf<SearchEngineSearchResponse.Warning>(),
            mutableListOf<String>(),
            mutableListOf<SearchEngineSearchResponse.Result>()
        )
    }

    private fun inputPattern(): ChartSearchInputPattern {
        return ChartSearchInputPattern(
            "crypto",
            "BINANCE_USDT_FUTURES",
            "BTCUSDT",
            "BINANCE",
            "1h",
            "perpetual_future",
            "derivative",
            "binance",
            1,
            1.0,
            "database_with_image_tail",
            java.util.List.of<Any>(java.util.Map.of("x", 0, "y", 0.22)),
            null
        )
    }

    private fun effectiveSearchOptions(): ChartSearchEffectiveOptions {
        return ChartSearchEffectiveOptions(
            "fixed_window",
            48,
            "l2",
            20,
            ChartSearchEffectiveOptions.Filters(
                mutableListOf<String>("USD_M_FUTURES"),
                "ANY_TIMEFRAME",
                "ANY_SYMBOL",
                "ANY_ASSET_CLASS",
                "ANY",
                "ANY",
                null,
                null,
                mutableListOf<String>(),
                null,
                null,
                null,
                null
            ),
            ChartSearchEffectiveOptions.RerankWeights(0.3, 0.3, 0.2, 0.15, 0.05)
        )
    }

    private fun cashResultsResponse(): SearchEngineSearchResponse {
        val candidateListing = java.util.Map.of<String, Any?>(
            "listingId", "binance-spot-btcusdt",
            "symbol", "BTCUSDT",
            "displayName", "BTC/USDT",
            "assetClass", "crypto",
            "exchange", "BINANCE",
            "marketType", "SPOT",
            "instrumentType", "spot_pair",
            "productForm", "cash",
            "dataProvider", "binance",
            "currency", "USDT"
        )
        val chartTarget = java.util.Map.of<String, Any?>(
            "listingId", "binance-spot-btcusdt",
            "timeframe", "1d",
            "startTime", 1735689600L,
            "endTime", 1739836800L,
            "highlightStartTime", 1735689600L,
            "highlightEndTime", 1739836800L
        )
        return SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            null,
            java.util.Map.of<String, Any?>(
                "status", "succeeded",
                "resultCount", 1,
                "results", java.util.List.of<MutableMap<String, Any?>?>(
                    java.util.Map.of<String, Any?>(
                        "rank", 1,
                        "similarityScore", 0.93,
                        "candidateListing", candidateListing,
                        "chartTarget", chartTarget
                    )
                )
            ),
            null,
            null,
            null,
            mutableListOf<SearchEngineSearchResponse.Warning>(),
            mutableListOf<String>(),
            mutableListOf<SearchEngineSearchResponse.Result>()
        )
    }

    private fun sourceChart(): ChartSearchSourceChart {
        return ChartSearchSourceChart(
            "image",
            "stock",
            "온코닉테라퓨틱스",
            null,
            "KRX",
            "1d",
            ChartSearchSourceDateRange(
                Instant.parse("2025-08-06T15:00:00Z"),
                Instant.parse("2026-08-05T15:00:00Z")
            ),
            "common_stock",
            "cash",
            "candlestick",
            0.9,
            mutableListOf<String>("25/08/07", "10/01", "08/06"),
            true
        )
    }

    private fun sourceChartContext(): MutableMap<String, Any?> {
        val sourceChart: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        sourceChart.put("sourceType", "image")
        sourceChart.put("assetClass", "equity")
        sourceChart.put("instrumentName", "온코닉테라퓨틱스")
        sourceChart.put("symbol", null)
        sourceChart.put("exchange", "KRX")
        sourceChart.put("interval", "1d")
        sourceChart.put(
            "dateRange", java.util.Map.of<String, String>(
                "start_time", "2025-08-07T00:00:00+09:00",
                "end_time", "2026-08-06T00:00:00+09:00"
            )
        )
        sourceChart.put("instrumentType", "common_stock")
        sourceChart.put("productForm", "cash")
        sourceChart.put("chartType", "candlestick")
        sourceChart.put("confidence", 0.9)
        sourceChart.put("visibleTimeTicks", mutableListOf<String>("25/08/07", "10/01", "08/06"))
        sourceChart.put("dateRangeIsInferred", true)
        return sourceChart
    }

    private class TestTransactionManager : PlatformTransactionManager {
        override fun getTransaction(definition: TransactionDefinition?): TransactionStatus {
            return SimpleTransactionStatus()
        }

        override fun commit(status: TransactionStatus) {
        }

        override fun rollback(status: TransactionStatus) {
        }
    }

    companion object { private const val IMAGE_REPLACEMENT_MESSAGE = "차트정보를 인식할 수 없습니다. 다른 이미지를 첨부해 주세요." }
}
