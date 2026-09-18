package wcwdfu.weasel.search.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.chat.service.ChatAttachmentService;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity;
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties;
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.domain.ChartSearchResultSet;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.search.infra.ChartSearchResultSetRepository;
import wcwdfu.weasel.search.infra.SearchEngineClient;
import wcwdfu.weasel.search.infra.SearchEngineResultsRequest;
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;

@Service
public class ChartSearchJobService {

    private static final Logger log = LoggerFactory.getLogger(ChartSearchJobService.class);

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChartSearchResultSetRepository resultSetRepository;
    private final ChatThreadRepository threadRepository;
    private final ChartSearchStreamService streamService;
    private final ChatAttachmentStorage attachmentStorage;
    private final ChatAttachmentService attachmentService;
    private final SearchEngineClient searchEngineClient;
    private final ChartSearchExecutionIdentity executionIdentity;
    private final ChartSearchExecutionProperties executionProperties;
    private final ChartSearchMetrics metrics;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate requiresNewTransactionTemplate;

    public ChartSearchJobService(
        ChartSearchRequestRepository searchRequestRepository,
        ChartSearchResultSetRepository resultSetRepository,
        ChatThreadRepository threadRepository,
        ChartSearchStreamService streamService,
        ChatAttachmentStorage attachmentStorage,
        ChatAttachmentService attachmentService,
        SearchEngineClient searchEngineClient,
        ChartSearchExecutionIdentity executionIdentity,
        ChartSearchExecutionProperties executionProperties,
        ChartSearchMetrics metrics,
        PlatformTransactionManager transactionManager
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.resultSetRepository = resultSetRepository;
        this.threadRepository = threadRepository;
        this.streamService = streamService;
        this.attachmentStorage = attachmentStorage;
        this.attachmentService = attachmentService;
        this.searchEngineClient = searchEngineClient;
        this.executionIdentity = executionIdentity;
        this.executionProperties = executionProperties;
        this.metrics = metrics;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTransactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public boolean start(Long searchRequestId) {
        Boolean started = transactionTemplate.execute(status -> {
            ChartSearchRequest request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
            if (request.getStatus() != ChartSearchRequestStatus.PENDING) {
                return false;
            }
            if (!executionIdentity.ownerId().equals(request.getExecutionOwner())) {
                return false;
            }

            Instant now = Instant.now();
            request.markRunning(
                executionIdentity.ownerId(),
                now,
                executionProperties.leaseExpiresAt(now)
            );
            String message = "Searching similar historical chart windows.";
            ChatMessage assistantMessage = request.getAssistantMessage();
            Map<String, Object> assistantContentJson = ChartSearchAssistantContent.running(request, message);
            assistantMessage.replaceContent(message, assistantContentJson);
            updateThreadPreview(request.getThread(), message, assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
            return true;
        });
        return Boolean.TRUE.equals(started);
    }

    public void completeWithSearchEngine(Long searchRequestId) {
        JobInput input = loadJobInput(searchRequestId);
        if (input == null) {
            return;
        }

        try {
            JobImage image = loadImage(input.imageReference());
            SearchEngineSearchResponse inputPatternResponse =
                searchEngineClient.inputPattern(input.request(), image.filename(), image.content());
            if (isCancelled(searchRequestId)) return;
            if (inputPatternResponse == null) {
                throw new IllegalStateException("Search engine input pattern response was empty.");
            }
            if ("needs_clarification".equals(inputPatternResponse.status())) {
                completeWithNeedsInput(searchRequestId, inputPatternResponse);
                return;
            }
            if (!"ok".equals(inputPatternResponse.status())) {
                completeWithFailedResponse(searchRequestId, inputPatternResponse);
                return;
            }
            requireProgressivePayload(
                inputPatternResponse,
                "input_pattern",
                ChartSearchResultPayloadMapper.inputPattern(inputPatternResponse)
            );
            requireProgressivePayload(
                inputPatternResponse,
                "search_context",
                ChartSearchResultPayloadMapper.searchContext(inputPatternResponse)
            );
            validateEffectiveOptionsContract(inputPatternResponse);
            List<String> missingScopedMetadata = ChartSearchScopeMetadataValidator.missingRequiredMetadata(
                input.request(),
                ChartSearchResultPayloadMapper.inputPattern(inputPatternResponse)
            );
            if (!missingScopedMetadata.isEmpty()) {
                completeWithNeedsInput(searchRequestId, inputPatternResponse, missingScopedMetadata);
                return;
            }

            SearchEngineResultsRequest resultsRequest = saveInputPattern(searchRequestId, inputPatternResponse);
            if (resultsRequest == null) {
                return;
            }
            if (!isRunning(searchRequestId)) return;

            SearchEngineSearchResponse resultsResponse = searchEngineClient.results(resultsRequest);
            if (isCancelled(searchRequestId)) return;
            if (resultsResponse == null) {
                throw new IllegalStateException("Search engine results response was empty.");
            }
            if ("needs_clarification".equals(resultsResponse.status())) {
                completeWithNeedsInput(searchRequestId, resultsResponse);
                return;
            }
            if (!"ok".equals(resultsResponse.status()) && !"not_found".equals(resultsResponse.status())) {
                completeWithFailedResponse(searchRequestId, resultsResponse);
                return;
            }
            requireProgressivePayload(resultsResponse, "result_set", resultsResponse.resultSet());

            completeWithResults(searchRequestId, resultsResponse);
        } finally {
            cleanupRejectedImage(searchRequestId);
            deleteAnalysisImage(searchRequestId, input.analysisImage());
        }
    }

    private void requireProgressivePayload(
        SearchEngineSearchResponse response,
        String fieldName,
        ChartSearchInputPattern payload
    ) {
        if (payload == null) {
            throw missingProgressivePayload(response, fieldName);
        }
    }

    private void requireProgressivePayload(
        SearchEngineSearchResponse response,
        String fieldName,
        Map<String, Object> payload
    ) {
        if (payload == null || payload.isEmpty()) {
            throw missingProgressivePayload(response, fieldName);
        }
    }

    private IllegalStateException missingProgressivePayload(
        SearchEngineSearchResponse response,
        String fieldName
    ) {
        return new IllegalStateException(
            "Search engine response for request %s is missing %s."
                .formatted(response.requestId(), fieldName)
        );
    }

    private void validateEffectiveOptionsContract(SearchEngineSearchResponse response) {
        ChartSearchEffectiveOptions effectiveOptions = response.effectiveSearchOptions();
        String effectiveOptionsHash = normalizeBlankToNull(response.effectiveSearchOptionsHash());
        if (effectiveOptions == null && effectiveOptionsHash == null) {
            return;
        }
        if (effectiveOptions == null || effectiveOptionsHash == null) {
            throw new IllegalStateException(
                "Search engine effective options and hash must be returned together."
            );
        }
        Object contextHash = response.searchContext().get("effectiveSearchOptionsHash");
        if (!effectiveOptionsHash.equals(contextHash)) {
            throw new IllegalStateException(
                "Search engine effective options hash does not match search context."
            );
        }
    }

    private JobInput loadJobInput(Long searchRequestId) {
        return transactionTemplate.execute(status -> {
            ChartSearchRequest request = searchRequestRepository.findById(searchRequestId)
                .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
            if (request.getStatus() != ChartSearchRequestStatus.RUNNING) {
                return null;
            }
            return new JobInput(
                SearchEngineSearchRequest.from(request),
                imageReference(request)
            );
        });
    }

    private SearchEngineResultsRequest saveInputPattern(Long searchRequestId, SearchEngineSearchResponse response) {
        return transactionTemplate.execute(status -> {
            ChartSearchRequest request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
            if (request.getStatus() != ChartSearchRequestStatus.RUNNING) {
                return null;
            }
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response));
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response));
            ChartSearchEffectiveOptions effectiveOptions = response.effectiveSearchOptions() == null
                ? SearchEngineSearchRequest.from(request).searchOptions()
                : response.effectiveSearchOptions();
            request.attachEffectiveSearchOptions(
                effectiveOptions,
                response.effectiveSearchOptionsHash()
            );
            request.renewExecutionLease(
                executionIdentity.ownerId(),
                executionProperties.leaseExpiresAt(Instant.now())
            );

            String message = "Input chart pattern is ready. Searching similar historical chart windows.";
            ChatMessage assistantMessage = request.getAssistantMessage();
            Map<String, Object> assistantContentJson = ChartSearchAssistantContent.running(request, message);
            assistantMessage.replaceContent(message, assistantContentJson);
            updateThreadPreview(request.getThread(), message, assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
            return SearchEngineResultsRequest.from(request);
        });
    }

    private void completeWithResults(Long searchRequestId, SearchEngineSearchResponse response) {
        transactionTemplate.executeWithoutResult(status -> {
            ChartSearchRequest request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
            if (request.getStatus() != ChartSearchRequestStatus.RUNNING) {
                return;
            }
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response));
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response));

            int resultCount = ChartSearchResultPayloadMapper.resultCount(response);
            Map<String, Object> summary = ChartSearchResultPayloadMapper.summary(response, resultCount);
            Map<String, Object> resultSetJson = ChartSearchResultPayloadMapper.resultSet(response, resultCount, summary);

            resultSetRepository.findBySearchRequestId(request.getId())
                .ifPresentOrElse(
                    resultSet -> resultSet.replaceResults(resultCount, summary, resultSetJson),
                    () -> resultSetRepository.save(new ChartSearchResultSet(request, resultCount, summary, resultSetJson))
                );

            request.attachAnalysisData(null, null, ChartSearchResultPayloadMapper.queryFeature(response));
            String message = resultCount == 0
                ? "No similar historical chart windows were found."
                : "Found " + resultCount + " similar historical chart windows.";
            ChatMessage assistantMessage = request.getAssistantMessage();
            request.markSucceeded(assistantMessage);
            Map<String, Object> assistantContentJson =
                ChartSearchAssistantContent.succeeded(request, message, resultSetJson);
            assistantMessage.replaceContent(message, assistantContentJson);
            updateThreadPreview(request.getThread(), message, assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
        });
    }

    private void completeWithFailedResponse(Long searchRequestId, SearchEngineSearchResponse response) {
        transactionTemplate.executeWithoutResult(status -> {
            ChartSearchRequest request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
            if (request.getStatus() != ChartSearchRequestStatus.RUNNING) {
                return;
            }
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response));
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response));

            SearchEngineSearchResponse.Warning failureWarning = failureWarning(response);
            String responseStatus = response.status() == null ? "unknown" : response.status();
            ChartSearchErrorCode errorCode = publicErrorCode(responseStatus, failureWarning);
            String errorMessage = failureWarning == null
                ? "Search engine returned status: " + responseStatus
                : failureMessage(failureWarning);
            ChatMessage assistantMessage = request.getAssistantMessage();
            request.markFailed(errorCode.name(), errorMessage);
            Map<String, Object> assistantContentJson = ChartSearchAssistantContent.failed(request, errorCode);
            assistantMessage.replaceContent("", assistantContentJson);
            updateThreadPreview(request.getThread(), "", assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
        });
    }

    private ChartSearchErrorCode publicErrorCode(
        String responseStatus,
        SearchEngineSearchResponse.Warning failureWarning
    ) {
        String sourceCode = failureWarning == null ? null : normalizeBlankToNull(failureWarning.code());
        if ("metadata_extraction_failed".equals(sourceCode)) {
            return ChartSearchErrorCode.IMAGE_ANALYSIS_FAILED;
        }
        if ("image_candle_extraction_failed".equals(sourceCode)
            || "image_tail_patch_failed".equals(sourceCode)) {
            return ChartSearchErrorCode.PATTERN_EXTRACTION_FAILED;
        }
        if ("invalid_request".equals(responseStatus) || "invalid_search_option".equals(sourceCode)) {
            return ChartSearchErrorCode.INVALID_REQUEST;
        }
        return ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR;
    }

    private SearchEngineSearchResponse.Warning failureWarning(SearchEngineSearchResponse response) {
        if (response.warnings() == null) return null;
        SearchEngineSearchResponse.Warning fallback = null;
        for (int index = response.warnings().size() - 1; index >= 0; index--) {
            SearchEngineSearchResponse.Warning warning = response.warnings().get(index);
            if (warning == null) continue;
            String code = normalizeBlankToNull(warning.code());
            if (code != null && fallback == null) fallback = warning;
            if (code != null && code.endsWith("_failed")) return warning;
        }
        return fallback;
    }

    private String failureMessage(SearchEngineSearchResponse.Warning warning) {
        String message = normalizeBlankToNull(warning.message());
        return message == null
            ? "Search engine reported failure: " + warning.code()
            : "Search engine reported %s: %s".formatted(warning.code(), message);
    }

    private JobImageReference imageReference(ChartSearchRequest request) {
        String fallbackFilename = filename(request);
        return ChartSearchAnalysisImageReference.fromJson(request.getAnalysisImageJson(), fallbackFilename)
            .map(analysisImage -> new JobImageReference(
                analysisImage.filename(),
                analysisImage.storageProvider(),
                analysisImage.storageKey(),
                analysisImage.mimeType(),
                analysisImage.fileSizeBytes(),
                analysisImage
            ))
            .orElseGet(() -> displayImageReference(request, fallbackFilename));
    }

    private JobImageReference displayImageReference(ChartSearchRequest request, String fallbackFilename) {
        ChatAttachment attachment = request.getImageAttachment();
        return new JobImageReference(
            fallbackFilename,
            attachment.getStorageProvider(),
            attachment.getStorageKey(),
            attachment.getMimeType(),
            attachment.getFileSizeBytes(),
            null
        );
    }

    private JobImage loadImage(JobImageReference reference) {
        StoredChatAttachmentContent content = attachmentStorage.load(
            reference.storageProvider(),
            reference.storageKey(),
            reference.mimeType(),
            reference.fileSizeBytes()
        );
        return new JobImage(reference.filename(), content);
    }

    private void deleteAnalysisImage(Long searchRequestId, ChartSearchAnalysisImageReference analysisImage) {
        if (analysisImage == null) {
            return;
        }
        try {
            analysisImage.delete(attachmentStorage);
            requiresNewTransactionTemplate.executeWithoutResult(status -> searchRequestRepository.findByIdForUpdate(searchRequestId)
                .ifPresent(request -> request.markAnalysisImageDeleted(Instant.now())));
        } catch (RuntimeException exception) {
            log.warn(
                "Failed to delete chart search analysis image. searchRequestId={}, storageProvider={}, storageKey={}",
                searchRequestId,
                analysisImage.storageProvider(),
                analysisImage.storageKey(),
                exception
            );
        }
    }

    private String filename(ChartSearchRequest request) {
        String originalFilename = request.getImageAttachment().getOriginalFilename();
        if (originalFilename != null && !originalFilename.isBlank()) {
            return originalFilename;
        }
        return "chart-search-%d.jpg".formatted(request.getId());
    }

    private void completeWithNeedsInput(Long searchRequestId, SearchEngineSearchResponse response) {
        completeWithNeedsInput(searchRequestId, response, response.missingFields());
    }

    private void completeWithNeedsInput(
        Long searchRequestId,
        SearchEngineSearchResponse response,
        List<String> missingFields
    ) {
        SearchEngineSearchResponse.Warning replacementWarning = imageReplacementWarning(response);
        List<String> normalizedMissingFields = ChartSearchClarificationContract.normalizeMissingFields(missingFields);
        transactionTemplate.executeWithoutResult(status -> {
            ChartSearchRequest request = searchRequestRepository.findByIdForUpdate(searchRequestId)
                .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
            if (request.getStatus() != ChartSearchRequestStatus.RUNNING) {
                // A late rejection must still remove the image after execution recovery has ended the search.
                if (replacementWarning != null && request.getStatus() != ChartSearchRequestStatus.CANCELLED) {
                    request.getImageAttachment().requireImageReplacement();
                }
                return;
            }
            if (replacementWarning != null) {
                String diagnosticMessage = normalizeBlankToNull(replacementWarning.message());
                if (diagnosticMessage == null) diagnosticMessage = "Image replacement is required.";
                request.requireImageReplacement(diagnosticMessage);
                Map<String, Object> content = ChartSearchAssistantContent.needsInput(
                    request,
                    request.getErrorCode(),
                    List.of("image"),
                    ChartSearchClarificationContract.warningCodes(
                        response.warnings(),
                        ChartSearchClarificationContract.IMAGE_REPLACEMENT_REQUIRED
                    )
                );
                ChatMessage assistantMessage = request.getAssistantMessage();
                assistantMessage.replaceContent("", content);
                updateThreadPreview(request.getThread(), "", assistantMessage.getCreatedAt());
                publishAfterCommit(request, assistantMessage, content);
                return;
            }
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response));
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response));

            String errorCode = ChartSearchClarificationContract.SEARCH_NEEDS_INPUT;
            request.markNeedsInput(errorCode, diagnosticMissingFieldsMessage(normalizedMissingFields));
            Map<String, Object> assistantContentJson = ChartSearchAssistantContent.needsInput(
                request,
                errorCode,
                normalizedMissingFields,
                ChartSearchClarificationContract.warningCodes(
                    response.warnings(),
                    ChartSearchClarificationContract.MISSING_CHART_METADATA
                )
            );
            ChatMessage assistantMessage = request.getAssistantMessage();
            assistantMessage.replaceContent("", assistantContentJson);
            updateThreadPreview(request.getThread(), "", assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
        });
    }

    private String diagnosticMissingFieldsMessage(List<String> missingFields) {
        if (missingFields == null || missingFields.isEmpty()) {
            return "Missing chart metadata.";
        }
        return "Missing chart metadata: " + String.join(", ", missingFields);
    }

    private SearchEngineSearchResponse.Warning imageReplacementWarning(SearchEngineSearchResponse response) {
        if (response.warnings() == null) return null;
        return response.warnings().stream()
            .filter(warning -> warning != null
                && ChartSearchClarificationContract.IMAGE_REPLACEMENT_REQUIRED.equals(warning.code()))
            .findFirst()
            .orElse(null);
    }

    public void cleanupRejectedImage(Long searchRequestId) {
        try {
            requiresNewTransactionTemplate.executeWithoutResult(status -> {
                ChartSearchRequest request = searchRequestRepository.findByIdForUpdate(searchRequestId).orElse(null);
                if (request == null) return;
                ChatAttachment attachment = request.getImageAttachment();
                if (!attachment.isImageReplacementRequired() || attachment.isContentDeleted()) return;
                attachmentService.deleteStoredContent(attachment);
                attachment.markContentDeleted(Instant.now());
            });
        } catch (RuntimeException exception) {
            log.warn("Failed to delete rejected chart image. searchRequestId={}", searchRequestId, exception);
        }
    }

    private String normalizeBlankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public boolean failIfActive(
        Long searchRequestId,
        ChartSearchErrorCode errorCode,
        String errorMessage
    ) {
        FailedSearch failedSearch = requiresNewTransactionTemplate.execute(status -> {
            ChartSearchRequest request = searchRequestRepository.findByIdForUpdate(searchRequestId).orElse(null);
            if (request == null || !isActive(request.getStatus())) {
                return null;
            }
            ChatMessage assistantMessage = request.getAssistantMessage();
            request.markFailed(errorCode.name(), errorMessage);
            Map<String, Object> assistantContentJson = ChartSearchAssistantContent.failed(request, errorCode);
            assistantMessage.replaceContent("", assistantContentJson);
            updateThreadPreview(request.getThread(), "", assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
            ChartSearchAnalysisImageReference analysisImage = ChartSearchAnalysisImageReference.fromJson(
                request.getAnalysisImageJson(),
                filename(request)
            ).orElse(null);
            return new FailedSearch(analysisImage);
        });
        if (failedSearch == null) {
            return false;
        }
        deleteAnalysisImage(searchRequestId, failedSearch.analysisImage());
        return true;
    }

    public void cleanupAnalysisImage(Long searchRequestId) {
        ChartSearchAnalysisImageReference analysisImage = transactionTemplate.execute(status ->
            searchRequestRepository.findById(searchRequestId)
                .flatMap(request -> ChartSearchAnalysisImageReference.fromJson(
                    request.getAnalysisImageJson(),
                    filename(request)
                ))
                .orElse(null)
        );
        deleteAnalysisImage(searchRequestId, analysisImage);
    }

    private boolean isActive(ChartSearchRequestStatus status) {
        return status == ChartSearchRequestStatus.PENDING || status == ChartSearchRequestStatus.RUNNING;
    }

    private boolean isRunning(Long searchRequestId) {
        Boolean running = transactionTemplate.execute(status -> searchRequestRepository.findById(searchRequestId)
            .map(request -> request.getStatus() == ChartSearchRequestStatus.RUNNING)
            .orElse(false));
        return Boolean.TRUE.equals(running);
    }

    private boolean isCancelled(Long searchRequestId) {
        Boolean cancelled = transactionTemplate.execute(status -> searchRequestRepository.findById(searchRequestId)
            .map(request -> request.getStatus() == ChartSearchRequestStatus.CANCELLED)
            .orElse(false));
        return Boolean.TRUE.equals(cancelled);
    }

    private void updateThreadPreview(ChatThread thread, String message, Instant messageCreatedAt) {
        thread.replaceLastMessagePreview(message, messageCreatedAt);
        threadRepository.flush();
    }

    private void publishAfterCommit(
        ChartSearchRequest request,
        ChatMessage assistantMessage,
        Map<String, Object> assistantContentJson
    ) {
        metrics.recordOutcomeAfterCommit(request);
        ChartSearchStreamEvent event = new ChartSearchStreamEvent(
            request.getId(),
            request.getThread().getId(),
            request.getUserMessage().getId(),
            assistantMessage.getId(),
            request.getStatus().name(),
            request.getStage().name(),
            assistantContentJson,
            request.getCompletedAt() == null ? null : request.getCompletedAt().getEpochSecond()
        );
        Runnable publish = () -> streamService.publish(
            request.getUserAccount().getId(),
            request.getThread().getId(),
            event
        );
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            publish.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publish.run();
            }
        });
    }

    private record JobInput(
        SearchEngineSearchRequest request,
        JobImageReference imageReference
    ) {

        ChartSearchAnalysisImageReference analysisImage() {
            return imageReference.analysisImage();
        }
    }

    private record JobImageReference(
        String filename,
        String storageProvider,
        String storageKey,
        String mimeType,
        long fileSizeBytes,
        ChartSearchAnalysisImageReference analysisImage
    ) {
    }

    private record JobImage(
        String filename,
        StoredChatAttachmentContent content
    ) {
    }

    private record FailedSearch(ChartSearchAnalysisImageReference analysisImage) {
    }

}
