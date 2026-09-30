package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchProductFormScope;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.domain.ChartSearchSourceChart;
import wcwdfu.weasel.search.domain.ChartSearchSourceDateRange;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity;
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties;
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.search.infra.ChartSearchResultSetRepository;
import wcwdfu.weasel.search.infra.SearchEngineClient;
import wcwdfu.weasel.search.infra.SearchEngineResultsRequest;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.AccountTier;

class ChartSearchJobServiceTest {

    private static final String IMAGE_REPLACEMENT_MESSAGE =
        "차트정보를 인식할 수 없습니다. 다른 이미지를 첨부해 주세요.";

    private final ChartSearchRequestRepository searchRequestRepository =
        org.mockito.Mockito.mock(ChartSearchRequestRepository.class);
    private final ChartSearchResultSetRepository resultSetRepository =
        org.mockito.Mockito.mock(ChartSearchResultSetRepository.class);
    private final ChatThreadRepository threadRepository = org.mockito.Mockito.mock(ChatThreadRepository.class);
    private final ChartSearchStreamService streamService = org.mockito.Mockito.mock(ChartSearchStreamService.class);
    private final ChatAttachmentStorage attachmentStorage = org.mockito.Mockito.mock(ChatAttachmentStorage.class);
    private final SearchEngineClient searchEngineClient = org.mockito.Mockito.mock(SearchEngineClient.class);
    private final ChartSearchExecutionIdentity executionIdentity = new ChartSearchExecutionIdentity();
    private final ChartSearchExecutionProperties executionProperties = new ChartSearchExecutionProperties(120, 100);
    private final io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
        new io.micrometer.core.instrument.simple.SimpleMeterRegistry();

    private final ChartSearchJobService service = new ChartSearchJobService(
        searchRequestRepository,
        resultSetRepository,
        threadRepository,
        streamService,
        attachmentStorage,
        new wcwdfu.weasel.chat.service.ChatAttachmentService(
            org.mockito.Mockito.mock(wcwdfu.weasel.chat.infra.ChatAttachmentRepository.class), attachmentStorage
        ),
        searchEngineClient,
        executionIdentity,
        executionProperties,
        new ChartSearchMetrics(meters),
        new TestTransactionManager()
    );

    @Test
    void repeatedFailureAttemptsRecordOnlyOneCommittedOutcome() {
        ChartSearchRequest request = pendingRequestWithAnalysisImage();
        ReflectionTestUtils.setField(request, "createdAt", Instant.now().minusSeconds(3));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        assertThat(service.failIfActive(100L, ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT, "Timed out")).isTrue();
        assertThat(service.failIfActive(100L, ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT, "Timed out")).isFalse();
        assertThat(meters.get("weasel.search.completion").tag("outcome", "FAILED").timer().count()).isEqualTo(1);
    }

    @Test
    void startTransitionsAPendingRequestToRunning() {
        ChartSearchRequest request = pendingRequestWithAnalysisImage();
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));

        boolean started = service.start(100L);

        assertThat(started).isTrue();
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.RUNNING);
        assertThat(request.getStartedAt()).isNotNull();
        assertThat(request.getLeaseExpiresAt()).isAfter(request.getStartedAt());
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("status", "RUNNING")
            .containsEntry("stage", "ANALYZING_IMAGE");
    }

    @Test
    void capacityFailureReleasesResourcesAndPublishesItsPublicCode() {
        ChartSearchRequest request = pendingRequestWithAnalysisImage();
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));

        boolean failed = service.failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_CAPACITY_EXCEEDED,
            "Chart search executor capacity is temporarily full."
        );

        assertThat(failed).isTrue();
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.FAILED);
        assertThat(request.getErrorCode()).isEqualTo("SEARCH_CAPACITY_EXCEEDED");
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("status", "FAILED")
            .containsEntry("errorCode", "SEARCH_CAPACITY_EXCEEDED")
            .containsEntry("message", null)
            .doesNotContainKey("errorMessage");
        assertThat(request.getLeaseExpiresAt()).isNull();
        assertThat(request.getAnalysisImageJson()).containsKey("deletedAt");
        verify(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg");
        ArgumentCaptor<ChartSearchStreamEvent> event = ArgumentCaptor.forClass(ChartSearchStreamEvent.class);
        verify(streamService).publish(eq(1L), eq(10L), event.capture());
        assertThat(event.getValue().status()).isEqualTo("FAILED");
        assertThat(event.getValue().assistantContentJson())
            .containsEntry("errorCode", "SEARCH_CAPACITY_EXCEEDED");
    }

    @Test
    void failIfActiveImmediatelyFailsARunningRequest() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));

        boolean failed = service.failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
            "Search engine request timed out."
        );

        assertThat(failed).isTrue();
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.FAILED);
        assertThat(request.getErrorCode()).isEqualTo("SEARCH_ENGINE_TIMEOUT");
        assertThat(request.getLeaseExpiresAt()).isNull();
    }

    @Test
    void needsInputDoesNotOccupyAnExecutionLease() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();

        request.markNeedsInput("SEARCH_NEEDS_INPUT", "Missing chart metadata.");

        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.NEEDS_INPUT);
        assertThat(request.getLeaseExpiresAt()).isNull();
    }

    @Test
    void rejectedImageStopsBeforeResultsAndDeletesAllImageVariants() {
        ChartSearchRequest request = prepareImageReplacement(false);

        service.completeWithSearchEngine(100L);

        assertImageReplacement(request);
        verify(searchEngineClient, never()).results(any());
        verify(resultSetRepository, never()).save(any());
        verify(attachmentStorage).delete("LOCAL", "chat-attachments/test/display.jpg");
        verify(attachmentStorage).delete("LOCAL", "chat-attachments/test/preview.jpg");
        verify(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg");
        assertThat(request.getImageAttachment().isContentDeleted()).isTrue();
        assertThat(request.getAnalysisImageJson()).containsKey("deletedAt");
        assertThat(service.failIfActive(100L, ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT, "late timeout"))
            .isFalse();
        assertThat(service.start(100L)).isFalse();
        assertThat(meters.get("weasel.search.completion").tag("outcome", "NEEDS_INPUT").timer().count())
            .isEqualTo(1);
        ArgumentCaptor<ChartSearchStreamEvent> events = ArgumentCaptor.forClass(ChartSearchStreamEvent.class);
        verify(streamService).publish(eq(1L), eq(10L), events.capture());
        assertThat(events.getValue().assistantContentJson()).isEqualTo(request.getAssistantMessage().getContentJson());
    }

    @Test
    void imageReplacementFromResultsClearsThePreviousCheckpoint() {
        ChartSearchRequest request = prepareImageReplacement(true);

        service.completeWithSearchEngine(100L);

        assertImageReplacement(request);
        assertThat(request.getEffectiveSearchOptionsJson()).isNull();
        assertThat(request.getEffectiveSearchOptionsHash()).isNull();
        verify(resultSetRepository, never()).save(any());
    }

    @Test
    void rejectedImageWithoutAnalysisVariantDeletesTheDisplayFallback() {
        ChartSearchRequest request = prepareImageReplacement(false);
        ReflectionTestUtils.setField(request, "analysisImageJson", null);

        service.completeWithSearchEngine(100L);

        assertImageReplacement(request);
        verify(attachmentStorage).load("LOCAL", "chat-attachments/test/display.jpg", "image/jpeg", 111L);
        verify(attachmentStorage).delete("LOCAL", "chat-attachments/test/display.jpg");
        assertThat(request.getImageAttachment().isContentDeleted()).isTrue();
    }

    @Test
    void failedImageDeletionIsRetriedWithoutRetryingOrFailingTheSearch() {
        ChartSearchRequest request = prepareImageReplacement(false);
        org.mockito.Mockito.doThrow(new IllegalStateException("storage unavailable")).doNothing()
            .when(attachmentStorage).delete("LOCAL", "chat-attachments/test/preview.jpg");

        service.completeWithSearchEngine(100L);

        assertImageReplacement(request);
        assertThat(request.getImageAttachment().isContentDeleted()).isFalse();
        assertThat(request.getAnalysisImageJson()).containsKey("deletedAt");

        service.cleanupRejectedImage(100L);

        assertThat(request.getImageAttachment().isContentDeleted()).isTrue();
        assertImageReplacement(request);
        verify(searchEngineClient, never()).results(any());
        verify(attachmentStorage, org.mockito.Mockito.times(2))
            .delete("LOCAL", "chat-attachments/test/preview.jpg");
    }

    @Test
    void ordinaryClarificationKeepsTheDisplayImage() {
        ChartSearchRequest request = executeInputPatternFailure(
            "needs_clarification",
            new SearchEngineSearchResponse.Warning("missing_chart_metadata", "Symbol is missing."),
            List.of("symbol", "interval", "assetClass", "asset_class")
        );

        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.NEEDS_INPUT);
        assertThat(request.getErrorCode()).isEqualTo("SEARCH_NEEDS_INPUT");
        assertThat(request.getErrorMessage()).isEqualTo(
            "Missing chart metadata: symbol, timeframe, asset_class"
        );
        assertThat(request.getAssistantMessage().getContent()).isEmpty();
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("message", null)
            .containsEntry("errorCode", "SEARCH_NEEDS_INPUT")
            .containsEntry("missingFields", List.of("symbol", "timeframe", "asset_class"))
            .containsEntry("warnings", List.of(Map.of("code", "missing_chart_metadata")))
            .doesNotContainKey("errorMessage");
        ArgumentCaptor<ChartSearchStreamEvent> event = ArgumentCaptor.forClass(ChartSearchStreamEvent.class);
        verify(streamService).publish(eq(1L), eq(10L), event.capture());
        assertThat(event.getValue().assistantContentJson())
            .isEqualTo(request.getAssistantMessage().getContentJson());
        assertThat(request.getImageAttachment().isImageReplacementRequired()).isFalse();
        verify(attachmentStorage, never()).delete("LOCAL", "chat-attachments/test/display.jpg");
        verify(searchEngineClient, never()).results(any());
    }

    @Test
    void lateImageRejectionStillDeletesFilesAfterTimeoutRecovery() {
        ChartSearchRequest request = prepareImageReplacement(false);
        when(searchEngineClient.inputPattern(any(), any(), any())).thenAnswer(invocation -> {
            request.markFailed("SEARCH_ENGINE_TIMEOUT", "Execution lease expired.");
            return inputPatternFailureResponse("needs_clarification", List.of(
                new SearchEngineSearchResponse.Warning("image_replacement_required", IMAGE_REPLACEMENT_MESSAGE)
            ));
        });

        service.completeWithSearchEngine(100L);

        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.FAILED);
        assertThat(request.getErrorCode()).isEqualTo("SEARCH_ENGINE_TIMEOUT");
        assertThat(request.getImageAttachment().isImageReplacementRequired()).isTrue();
        assertThat(request.getImageAttachment().isContentDeleted()).isTrue();
        verify(attachmentStorage).delete("LOCAL", "chat-attachments/test/display.jpg");
        verify(attachmentStorage).delete("LOCAL", "chat-attachments/test/preview.jpg");
        verify(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg");
        verify(searchEngineClient, never()).results(any());
    }

    private ChartSearchRequest prepareImageReplacement(boolean fromResults) {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        ReflectionTestUtils.setField(request, "createdAt", Instant.now().minusSeconds(1));
        ReflectionTestUtils.setField(request.getImageAttachment(), "metadataJson", Map.of("variants", Map.of(
            "display", Map.of("storageKey", "chat-attachments/test/display.jpg"),
            "preview", Map.of("storageKey", "chat-attachments/test/preview.jpg")
        )));
        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        SearchEngineSearchResponse response = tools.jackson.databind.json.JsonMapper.builder().build().readValue(
            """
            {
              "status": "needs_clarification",
              "warnings": [{
                "code": "image_replacement_required",
                "message": "차트정보를 인식할 수 없습니다. 다른 이미지를 첨부해 주세요."
              }],
              "missing_fields": ["image"]
            }
            """, SearchEngineSearchResponse.class
        );
        when(searchEngineClient.inputPattern(any(), any(), any()))
            .thenReturn(fromResults ? inputPatternResponse() : response);
        if (fromResults) when(searchEngineClient.results(any())).thenReturn(response);
        return request;
    }

    private void assertImageReplacement(ChartSearchRequest request) {
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.NEEDS_INPUT);
        assertThat(request.getStage().name()).isEqualTo("ANALYZING_IMAGE");
        assertThat(request.getErrorCode()).isEqualTo("IMAGE_REPLACEMENT_REQUIRED");
        assertThat(request.getErrorMessage()).isEqualTo(IMAGE_REPLACEMENT_MESSAGE);
        assertThat(request.getCompletedAt()).isNotNull();
        assertThat(request.getLeaseExpiresAt()).isNull();
        assertThat(request.getInputPatternJson()).isNull();
        assertThat(request.getSearchContextJson()).isNull();
        assertThat(request.getImageAttachment().isImageReplacementRequired()).isTrue();
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("status", "NEEDS_INPUT")
            .containsEntry("errorCode", "IMAGE_REPLACEMENT_REQUIRED")
            .containsEntry("message", null)
            .containsEntry("missingFields", List.of("image"))
            .containsEntry("warnings", List.of(Map.of("code", "image_replacement_required")))
            .containsEntry("inputPattern", null)
            .containsEntry("resultSet", null)
            .doesNotContainKey("errorMessage");
        assertThat(request.getAssistantMessage().getContent()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"jpg,image/jpeg", "png,image/png"})
    void completeWithSearchEngineShouldUseAnalysisImageAndMarkItDeleted(String extension, String mimeType) {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        String filename = "analysis." + extension;
        String storageKey = "analysis-images/test/" + filename;
        Map<String, Object> reference = new LinkedHashMap<>(request.getAnalysisImageJson());
        reference.put("filename", filename);
        reference.put("storageKey", storageKey);
        reference.put("mimeType", mimeType);
        request.attachAnalysisImage(reference);
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            mimeType,
            3L
        );

        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", storageKey, mimeType, 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq(filename), same(analysisContent)))
            .thenReturn(inputPatternResponse());
        when(searchEngineClient.results(any())).thenReturn(resultsResponse());
        when(resultSetRepository.findBySearchRequestId(100L)).thenReturn(Optional.empty());

        service.completeWithSearchEngine(100L);

        verify(attachmentStorage).load("LOCAL", storageKey, mimeType, 3L);
        verify(attachmentStorage, never()).load(
            eq("LOCAL"),
            eq("chat-attachments/test/display.jpg"),
            eq("image/jpeg"),
            eq(111L)
        );
        verify(attachmentStorage).delete("LOCAL", storageKey);
        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.SUCCEEDED);
        assertThat(request.getAnalysisImageJson()).containsKey("deletedAt");
        assertThat(request.getInputPatternJson().extractionMethod())
            .isEqualTo("database_with_image_tail");
        assertThat(request.getSearchContextJson())
            .containsEntry("querySource", "db_ohlcv_with_image_tail")
            .containsEntry("contextSchemaVersion", "search-context-v1")
            .containsEntry("effectiveSearchOptionsHash", "effective-options-hash");
        assertThat(request.getEffectiveSearchOptionsJson()).isEqualTo(effectiveSearchOptions());
        assertThat(request.getEffectiveSearchOptionsHash()).isEqualTo("effective-options-hash");
        assertThat(request.getAssistantMessage().getContentJson())
            .extractingByKey("inputPattern")
            .isInstanceOfSatisfying(
                ChartSearchInputPattern.class,
                pattern -> assertThat(pattern.extractionMethod()).isEqualTo("database_with_image_tail")
            );

        ArgumentCaptor<SearchEngineResultsRequest> resultsRequestCaptor =
            ArgumentCaptor.forClass(SearchEngineResultsRequest.class);
        verify(searchEngineClient).results(resultsRequestCaptor.capture());
        assertThat(resultsRequestCaptor.getValue().inputPattern().extractionMethod())
            .isEqualTo("database_with_image_tail");
        assertThat(resultsRequestCaptor.getValue().searchContext())
            .containsEntry("querySource", "db_ohlcv_with_image_tail");
        assertThat(resultsRequestCaptor.getValue().searchOptions())
            .isEqualTo(effectiveSearchOptions());

        ArgumentCaptor<ChartSearchStreamEvent> eventCaptor = ArgumentCaptor.forClass(ChartSearchStreamEvent.class);
        verify(streamService, atLeastOnce()).publish(eq(1L), eq(10L), eventCaptor.capture());
        assertThat(eventCaptor.getAllValues())
            .anySatisfy(event -> assertThat(event.assistantContentJson())
                .extractingByKey("inputPattern")
                .isInstanceOfSatisfying(
                    ChartSearchInputPattern.class,
                    pattern -> assertThat(pattern.extractionMethod()).isEqualTo("database_with_image_tail")
                ));
    }

    @Test
    void cancellationAfterInputPatternStopsBeforeResultsAndPreservesCancelledState() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            "image/jpeg",
            3L
        );
        Instant cancelledAt = Instant.parse("2026-01-01T00:04:00Z");
        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq("analysis.jpg"), same(analysisContent)))
            .thenAnswer(invocation -> {
                request.markCancelled("SEARCH_SESSION_DELETED", "Search session was deleted.", cancelledAt);
                return inputPatternResponse();
            });

        service.completeWithSearchEngine(100L);

        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.CANCELLED);
        assertThat(request.getCompletedAt()).isEqualTo(cancelledAt);
        assertThat(request.getExecutionOwner()).isNull();
        assertThat(request.getLeaseExpiresAt()).isNull();
        verify(searchEngineClient, never()).results(any());
        verify(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg");
    }

    @Test
    void marketSymbolLookupFailurePersistsAndPublishesSearchEngineUnavailableWithoutExposingDiagnostics() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            "image/jpeg",
            3L
        );

        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq("analysis.jpg"), same(analysisContent)))
            .thenReturn(failedInputPatternResponse(List.of(
                new SearchEngineSearchResponse.Warning("low_image_quality", "Image quality is low."),
                new SearchEngineSearchResponse.Warning(
                    "market_symbol_lookup_failed",
                    "Market symbol repository connection was closed."
                )
            )));

        service.completeWithSearchEngine(100L);

        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.FAILED);
        assertThat(request.getErrorCode()).isEqualTo("SEARCH_ENGINE_UNAVAILABLE");
        assertThat(request.getErrorMessage()).isEqualTo(
            "Search engine reported market_symbol_lookup_failed: Market symbol repository connection was closed."
        );
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("errorCode", "SEARCH_ENGINE_UNAVAILABLE")
            .containsEntry("message", null)
            .doesNotContainKey("errorMessage");
        assertThat(request.getAssistantMessage().getContent()).isEmpty();
        ArgumentCaptor<ChartSearchStreamEvent> eventCaptor = ArgumentCaptor.forClass(ChartSearchStreamEvent.class);
        verify(streamService).publish(any(), any(), eventCaptor.capture());
        assertThat(eventCaptor.getValue().status()).isEqualTo("FAILED");
        assertThat(eventCaptor.getValue().assistantContentJson())
            .containsEntry("errorCode", "SEARCH_ENGINE_UNAVAILABLE")
            .doesNotContainKey("errorMessage");
        verify(searchEngineClient, never()).results(any());
    }

    @Test
    void failedResponseWithoutStructuredFailureUsesTheExistingStatusFallback() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            "image/jpeg",
            3L
        );

        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq("analysis.jpg"), same(analysisContent)))
            .thenReturn(failedInputPatternResponse(List.of()));

        service.completeWithSearchEngine(100L);

        assertThat(request.getErrorCode()).isEqualTo("UNKNOWN_SEARCH_ERROR");
        assertThat(request.getErrorMessage()).isEqualTo("Search engine returned status: failed");
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("errorCode", "UNKNOWN_SEARCH_ERROR")
            .containsEntry("message", null)
            .doesNotContainKey("errorMessage");
    }

    @Test
    void metadataExtractionFailureUsesTheImageAnalysisPublicCode() {
        ChartSearchRequest request = executeInputPatternFailure(
            "failed",
            new SearchEngineSearchResponse.Warning(
                "metadata_extraction_failed",
                "Metadata provider failed."
            )
        );

        assertThat(request.getErrorCode()).isEqualTo("IMAGE_ANALYSIS_FAILED");
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("errorCode", "IMAGE_ANALYSIS_FAILED")
            .doesNotContainKey("errorMessage");
    }

    @Test
    void candleExtractionFailureUsesThePatternExtractionPublicCode() {
        ChartSearchRequest request = executeInputPatternFailure(
            "failed",
            new SearchEngineSearchResponse.Warning(
                "image_candle_extraction_failed",
                "No usable chart pattern was extracted."
            )
        );

        assertThat(request.getErrorCode()).isEqualTo("PATTERN_EXTRACTION_FAILED");
    }

    @Test
    void invalidSearchEngineResponseUsesTheInvalidRequestPublicCode() {
        ChartSearchRequest request = executeInputPatternFailure(
            "invalid_request",
            new SearchEngineSearchResponse.Warning(
                "invalid_search_option",
                "Unsupported search option."
            )
        );

        assertThat(request.getErrorCode()).isEqualTo("INVALID_REQUEST");
    }

    @Test
    void unknownSearchEngineFailureKeepsTheUnknownPublicCode() {
        ChartSearchRequest request = executeInputPatternFailure(
            "failed",
            new SearchEngineSearchResponse.Warning(
                "completely_unknown_failure",
                "A new internal failure occurred."
            )
        );

        assertThat(request.getErrorCode()).isEqualTo("UNKNOWN_SEARCH_ERROR");
        assertThat(request.getErrorMessage())
            .contains("completely_unknown_failure")
            .contains("A new internal failure occurred.");
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("errorCode", "UNKNOWN_SEARCH_ERROR")
            .doesNotContainKey("errorMessage");
    }

    @Test
    void mismatchedEffectiveOptionsHashShouldStopBeforeResults() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            "image/jpeg",
            3L
        );
        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq("analysis.jpg"), same(analysisContent)))
            .thenReturn(inputPatternResponse("different-context-hash"));

        assertThatThrownBy(() -> service.completeWithSearchEngine(100L))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("does not match search context");
        verify(searchEngineClient, never()).results(any());
        verify(attachmentStorage).delete("LOCAL", "analysis-images/test/analysis.jpg");
    }

    @Test
    void imageExtractedStockWithoutSourceSymbolContinuesToResultsAndPreservesSourceChart() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            "image/jpeg",
            3L
        );

        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq("analysis.jpg"), same(analysisContent)))
            .thenReturn(stockInputPatternResponse());
        when(searchEngineClient.results(any())).thenReturn(cashResultsResponse());
        when(resultSetRepository.findBySearchRequestId(100L)).thenReturn(Optional.empty());

        service.completeWithSearchEngine(100L);

        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.SUCCEEDED);
        assertThat(request.getStatus()).isNotEqualTo(ChartSearchRequestStatus.NEEDS_INPUT);
        assertThat(request.getInputPatternJson())
            .extracting(ChartSearchInputPattern::symbol, ChartSearchInputPattern::timeframe)
            .containsOnlyNulls();
        assertThat(request.getInputPatternJson().sourceChart()).isEqualTo(sourceChart());
        assertThat(request.getInputPatternJson())
            .extracting(
                ChartSearchInputPattern::assetClass,
                ChartSearchInputPattern::instrumentType,
                ChartSearchInputPattern::productForm
            )
            .containsExactly("equity", "common_stock", "cash");
        assertThat(request.getAssistantMessage().getContentJson())
            .extractingByKey("inputPattern")
            .isInstanceOfSatisfying(
                ChartSearchInputPattern.class,
                pattern -> assertThat(pattern.sourceChart()).isEqualTo(sourceChart())
            );

        ArgumentCaptor<SearchEngineResultsRequest> resultsRequestCaptor =
            ArgumentCaptor.forClass(SearchEngineResultsRequest.class);
        verify(searchEngineClient).results(resultsRequestCaptor.capture());
        SearchEngineResultsRequest resultsRequest = resultsRequestCaptor.getValue();
        assertThat(resultsRequest.inputPattern().sourceChart()).isEqualTo(sourceChart());
        assertThat(resultsRequest.inputPattern())
            .extracting(ChartSearchInputPattern::symbol, ChartSearchInputPattern::timeframe)
            .containsOnlyNulls();
        assertThat(resultsRequest.searchContext())
            .containsEntry("querySource", "image_extracted")
            .containsEntry("sourceChart", sourceChartContext());
        assertThat(request.getAssistantMessage().getContentJson())
            .extractingByKey("resultSet")
            .isInstanceOfSatisfying(Map.class, resultSet -> {
                Map<?, ?> result = (Map<?, ?>) ((List<?>) resultSet.get("results")).get(0);
                Map<?, ?> candidateListing = (Map<?, ?>) result.get("candidateListing");
                assertThat(candidateListing.get("listingId")).isEqualTo("binance-spot-btcusdt");
                assertThat(candidateListing.get("productForm")).isEqualTo("cash");
                assertThat(result.containsKey("market")).isFalse();
            });
    }

    @Test
    void allAnyScopesAllowMissingSourceClassificationMetadata() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            "image/jpeg",
            3L
        );

        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq("analysis.jpg"), same(analysisContent)))
            .thenReturn(missingClassificationInputPatternResponse());
        when(searchEngineClient.results(any())).thenReturn(resultsResponse());
        when(resultSetRepository.findBySearchRequestId(100L)).thenReturn(Optional.empty());

        service.completeWithSearchEngine(100L);

        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.SUCCEEDED);
        assertThat(request.getInputPatternJson())
            .extracting(
                ChartSearchInputPattern::assetClass,
                ChartSearchInputPattern::instrumentType,
                ChartSearchInputPattern::productForm,
                ChartSearchInputPattern::symbol,
                ChartSearchInputPattern::timeframe
            )
            .containsOnlyNulls();
        verify(searchEngineClient).results(any(SearchEngineResultsRequest.class));
    }

    @Test
    void sameClassificationScopesRequireTheirSourceMetadata() {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        ReflectionTestUtils.setField(request, "assetScope", ChartSearchAssetScope.SAME_ASSET_CLASS);
        ReflectionTestUtils.setField(
            request,
            "instrumentTypeScope",
            ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE
        );
        ReflectionTestUtils.setField(
            request,
            "productFormScope",
            ChartSearchProductFormScope.SAME_PRODUCT_FORM
        );
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            "image/jpeg",
            3L
        );

        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq("analysis.jpg"), same(analysisContent)))
            .thenReturn(missingClassificationInputPatternResponse());

        service.completeWithSearchEngine(100L);

        assertThat(request.getStatus()).isEqualTo(ChartSearchRequestStatus.NEEDS_INPUT);
        assertThat(request.getErrorCode()).isEqualTo("SEARCH_NEEDS_INPUT");
        assertThat(request.getErrorMessage()).contains("asset_class", "instrument_type", "product_form");
        assertThat(request.getAssistantMessage().getContentJson())
            .containsEntry("missingFields", List.of("asset_class", "instrument_type", "product_form"))
            .containsEntry("warnings", List.of(Map.of("code", "missing_chart_metadata")));
        verify(searchEngineClient, never()).results(any());
    }

    private ChartSearchRequest runningRequestWithAnalysisImage() {
        ChartSearchRequest request = pendingRequestWithAnalysisImage();
        Instant startedAt = Instant.parse("2026-01-01T00:03:00Z");
        request.markRunning(
            executionIdentity.ownerId(),
            startedAt,
            executionProperties.leaseExpiresAt(startedAt)
        );
        return request;
    }

    private ChartSearchRequest pendingRequestWithAnalysisImage() {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "user",
            "User",
            null,
            Instant.parse("2026-01-01T00:00:00Z")
        );
        ReflectionTestUtils.setField(user, "id", 1L);

        ChatThread thread = new ChatThread(user, "Chart search");
        ReflectionTestUtils.setField(thread, "id", 10L);

        ChatMessage userMessage = new ChatMessage(
            thread,
            user,
            ChatMessageRole.USER,
            "find similar",
            Map.of()
        );
        ReflectionTestUtils.setField(userMessage, "id", 20L);
        ReflectionTestUtils.setField(userMessage, "createdAt", Instant.parse("2026-01-01T00:01:00Z"));

        ChatMessage assistantMessage = new ChatMessage(
            thread,
            null,
            ChatMessageRole.ASSISTANT,
            "Searching similar historical chart windows.",
            Map.of()
        );
        ReflectionTestUtils.setField(assistantMessage, "id", 21L);
        ReflectionTestUtils.setField(assistantMessage, "createdAt", Instant.parse("2026-01-01T00:02:00Z"));

        ChatAttachment attachment = new ChatAttachment(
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
            Map.of()
        );
        ReflectionTestUtils.setField(attachment, "id", 30L);

        ChartSearchRequest request = new ChartSearchRequest(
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
            Map.of("searchProfile", "fixed_window")
        );
        ReflectionTestUtils.setField(request, "id", 100L);
        request.attachAssistantMessage(assistantMessage);
        request.attachAnalysisImage(Map.of(
            "storageProvider", "LOCAL",
            "storageKey", "analysis-images/test/analysis.jpg",
            "filename", "analysis.jpg",
            "mimeType", "image/jpeg",
            "fileSizeBytes", 3L,
            "width", 640,
            "height", 360,
            "sha256", "analysis-sha256"
        ));
        Instant reservedAt = Instant.parse("2026-01-01T00:02:30Z");
        request.reserveExecution(executionIdentity.ownerId(), executionProperties.leaseExpiresAt(reservedAt));
        return request;
    }

    private SearchEngineSearchResponse inputPatternResponse() {
        return inputPatternResponse("effective-options-hash");
    }

    private SearchEngineSearchResponse failedInputPatternResponse(
        List<SearchEngineSearchResponse.Warning> warnings
    ) {
        return inputPatternFailureResponse("failed", warnings);
    }

    private ChartSearchRequest executeInputPatternFailure(
        String status,
        SearchEngineSearchResponse.Warning warning
    ) {
        return executeInputPatternFailure(status, warning, List.of());
    }

    private ChartSearchRequest executeInputPatternFailure(
        String status,
        SearchEngineSearchResponse.Warning warning,
        List<String> missingFields
    ) {
        ChartSearchRequest request = runningRequestWithAnalysisImage();
        StoredChatAttachmentContent analysisContent = new StoredChatAttachmentContent(
            new ByteArrayResource(new byte[] {1, 2, 3}),
            "image/jpeg",
            3L
        );
        when(searchRequestRepository.findById(100L)).thenReturn(Optional.of(request));
        when(searchRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(request));
        when(attachmentStorage.load("LOCAL", "analysis-images/test/analysis.jpg", "image/jpeg", 3L))
            .thenReturn(analysisContent);
        when(searchEngineClient.inputPattern(any(), eq("analysis.jpg"), same(analysisContent)))
            .thenReturn(inputPatternFailureResponse(status, List.of(warning), missingFields));

        service.completeWithSearchEngine(100L);
        return request;
    }

    private SearchEngineSearchResponse inputPatternFailureResponse(
        String status,
        List<SearchEngineSearchResponse.Warning> warnings
    ) {
        return inputPatternFailureResponse(status, warnings, List.of());
    }

    private SearchEngineSearchResponse inputPatternFailureResponse(
        String status,
        List<SearchEngineSearchResponse.Warning> warnings,
        List<String> missingFields
    ) {
        return new SearchEngineSearchResponse(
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
            List.of()
        );
    }

    private SearchEngineSearchResponse inputPatternResponse(String contextHash) {
        return new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "db_ohlcv_with_image_tail",
            inputPattern(),
            null,
            Map.of(
                "featureVersion", "chart-window-v1",
                "contextSchemaVersion", "search-context-v1",
                "effectiveSearchOptionsHash", contextHash,
                "querySource", "db_ohlcv_with_image_tail"
            ),
            effectiveSearchOptions(),
            "effective-options-hash",
            null,
            null,
            List.of(),
            List.of(),
            List.of()
        );
    }

    private SearchEngineSearchResponse stockInputPatternResponse() {
        return new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            new ChartSearchInputPattern(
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
                List.of(Map.of("x", 0, "y", 0.22)),
                sourceChart()
            ),
            null,
            Map.of(
                "querySource", "image_extracted",
                "sourceChart", sourceChartContext()
            ),
            new SearchEngineSearchResponse.Query(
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
            List.of(),
            List.of(),
            List.of()
        );
    }

    private SearchEngineSearchResponse missingClassificationInputPatternResponse() {
        return new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            new ChartSearchInputPattern(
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
                List.of(Map.of("x", 0, "y", 0.22)),
                null
            ),
            null,
            Map.of(
                "querySource", "image_extracted",
                "featureVersion", "chart-window-v1"
            ),
            new SearchEngineSearchResponse.Query(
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
            List.of(),
            List.of(),
            List.of()
        );
    }

    private SearchEngineSearchResponse resultsResponse() {
        return new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            null,
            Map.of("status", "succeeded", "resultCount", 0, "results", List.of()),
            null,
            null,
            null,
            List.of(),
            List.of(),
            List.of()
        );
    }

    private ChartSearchInputPattern inputPattern() {
        return new ChartSearchInputPattern(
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
            List.of(Map.of("x", 0, "y", 0.22)),
            null
        );
    }

    private ChartSearchEffectiveOptions effectiveSearchOptions() {
        return new ChartSearchEffectiveOptions(
            "fixed_window",
            48,
            "l2",
            20,
            new ChartSearchEffectiveOptions.Filters(
                List.of("USD_M_FUTURES"),
                "ANY_TIMEFRAME",
                "ANY_SYMBOL",
                "ANY_ASSET_CLASS",
                "ANY",
                "ANY",
                null,
                null,
                List.of(),
                null,
                null,
                null,
                null
            ),
            new ChartSearchEffectiveOptions.RerankWeights(0.3, 0.3, 0.2, 0.15, 0.05)
        );
    }

    private SearchEngineSearchResponse cashResultsResponse() {
        Map<String, Object> candidateListing = Map.of(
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
        );
        Map<String, Object> chartTarget = Map.of(
            "listingId", "binance-spot-btcusdt",
            "timeframe", "1d",
            "startTime", 1735689600L,
            "endTime", 1739836800L,
            "highlightStartTime", 1735689600L,
            "highlightEndTime", 1739836800L
        );
        return new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            null,
            Map.of(
                "status", "succeeded",
                "resultCount", 1,
                "results", List.of(Map.of(
                    "rank", 1,
                    "similarityScore", 0.93,
                    "candidateListing", candidateListing,
                    "chartTarget", chartTarget
                ))
            ),
            null,
            null,
            null,
            List.of(),
            List.of(),
            List.of()
        );
    }

    private ChartSearchSourceChart sourceChart() {
        return new ChartSearchSourceChart(
            "image",
            "stock",
            "온코닉테라퓨틱스",
            null,
            "KRX",
            "1d",
            new ChartSearchSourceDateRange(
                Instant.parse("2025-08-06T15:00:00Z"),
                Instant.parse("2026-08-05T15:00:00Z")
            ),
            "common_stock",
            "cash",
            "candlestick",
            0.9,
            List.of("25/08/07", "10/01", "08/06"),
            true
        );
    }

    private Map<String, Object> sourceChartContext() {
        Map<String, Object> sourceChart = new LinkedHashMap<>();
        sourceChart.put("sourceType", "image");
        sourceChart.put("assetClass", "equity");
        sourceChart.put("instrumentName", "온코닉테라퓨틱스");
        sourceChart.put("symbol", null);
        sourceChart.put("exchange", "KRX");
        sourceChart.put("interval", "1d");
        sourceChart.put("dateRange", Map.of(
            "start_time", "2025-08-07T00:00:00+09:00",
            "end_time", "2026-08-06T00:00:00+09:00"
        ));
        sourceChart.put("instrumentType", "common_stock");
        sourceChart.put("productForm", "cash");
        sourceChart.put("chartType", "candlestick");
        sourceChart.put("confidence", 0.9);
        sourceChart.put("visibleTimeTicks", List.of("25/08/07", "10/01", "08/06"));
        sourceChart.put("dateRangeIsInferred", true);
        return sourceChart;
    }

    private static final class TestTransactionManager implements PlatformTransactionManager {

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
