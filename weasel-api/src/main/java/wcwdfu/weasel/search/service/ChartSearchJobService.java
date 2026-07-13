package wcwdfu.weasel.search.service;

import java.time.Instant;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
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
    private final SearchEngineClient searchEngineClient;
    private final TransactionTemplate transactionTemplate;

    public ChartSearchJobService(
        ChartSearchRequestRepository searchRequestRepository,
        ChartSearchResultSetRepository resultSetRepository,
        ChatThreadRepository threadRepository,
        ChartSearchStreamService streamService,
        ChatAttachmentStorage attachmentStorage,
        SearchEngineClient searchEngineClient,
        PlatformTransactionManager transactionManager
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.resultSetRepository = resultSetRepository;
        this.threadRepository = threadRepository;
        this.streamService = streamService;
        this.attachmentStorage = attachmentStorage;
        this.searchEngineClient = searchEngineClient;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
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

            SearchEngineResultsRequest resultsRequest = saveInputPattern(searchRequestId, inputPatternResponse);
            if (resultsRequest == null) {
                return;
            }

            SearchEngineSearchResponse resultsResponse = searchEngineClient.results(resultsRequest);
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
            ChartSearchRequest request = searchRequestRepository.findById(searchRequestId)
                .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
            if (request.getStatus() != ChartSearchRequestStatus.RUNNING) {
                return null;
            }
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response));
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response));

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
            ChartSearchRequest request = searchRequestRepository.findById(searchRequestId)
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
            ChartSearchRequest request = searchRequestRepository.findById(searchRequestId)
                .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response));
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response));

            String responseStatus = response.status() == null ? "unknown" : response.status();
            String errorCode = "SEARCH_ENGINE_" + responseStatus.toUpperCase(java.util.Locale.ROOT);
            String errorMessage = "Search engine returned status: " + responseStatus;
            ChatMessage assistantMessage = request.getAssistantMessage();
            String message = "Search failed.";
            request.markFailed(errorCode, errorMessage);
            Map<String, Object> assistantContentJson = ChartSearchAssistantContent.failed(
                request,
                message,
                errorCode,
                errorMessage
            );
            assistantMessage.replaceContent(message, assistantContentJson);
            updateThreadPreview(request.getThread(), message, assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
        });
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
            transactionTemplate.executeWithoutResult(status -> searchRequestRepository.findById(searchRequestId)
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
        transactionTemplate.executeWithoutResult(status -> {
            ChartSearchRequest request = searchRequestRepository.findById(searchRequestId)
                .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
            request.attachInputPattern(ChartSearchResultPayloadMapper.inputPattern(response));
            request.attachSearchContext(ChartSearchResultPayloadMapper.searchContext(response));

            String errorCode = "SEARCH_NEEDS_INPUT";
            String errorMessage = "Search needs additional chart metadata.";
            request.markNeedsInput(errorCode, missingFieldsMessage(response));
            Map<String, Object> assistantContentJson = ChartSearchAssistantContent.needsInput(
                request,
                errorMessage,
                errorCode,
                missingFieldsMessage(response)
            );
            ChatMessage assistantMessage = request.getAssistantMessage();
            assistantMessage.replaceContent(errorMessage, assistantContentJson);
            updateThreadPreview(request.getThread(), errorMessage, assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
        });
    }

    private String missingFieldsMessage(SearchEngineSearchResponse response) {
        if (response.missingFields() == null || response.missingFields().isEmpty()) {
            return "Missing chart metadata.";
        }
        return "Missing chart metadata: " + String.join(", ", response.missingFields());
    }

    @Transactional
    public void fail(Long searchRequestId, String errorCode, String errorMessage) {
        searchRequestRepository.findById(searchRequestId).ifPresent(request -> {
            ChatMessage assistantMessage = request.getAssistantMessage();
            String message = "Search failed.";
            request.markFailed(errorCode, errorMessage);
            Map<String, Object> assistantContentJson = ChartSearchAssistantContent.failed(
                request,
                message,
                errorCode,
                errorMessage
            );
            assistantMessage.replaceContent(message, assistantContentJson);
            updateThreadPreview(request.getThread(), message, assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
        });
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

}
