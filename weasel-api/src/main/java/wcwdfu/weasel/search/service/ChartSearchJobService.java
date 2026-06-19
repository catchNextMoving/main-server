package wcwdfu.weasel.search.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.domain.ChartSearchResultSet;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.search.infra.ChartSearchResultSetRepository;
import wcwdfu.weasel.search.infra.SearchEngineClient;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;

@Service
public class ChartSearchJobService {

    private static final int CHART_PREVIEW_LIMIT = 4;
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Object> OBJECT_TYPE = new TypeReference<>() {
    };

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChartSearchResultSetRepository resultSetRepository;
    private final ChatThreadRepository threadRepository;
    private final ChartSearchStreamService streamService;
    private final ChatAttachmentStorage attachmentStorage;
    private final SearchEngineClient searchEngineClient;
    private final ObjectMapper objectMapper;

    public ChartSearchJobService(
        ChartSearchRequestRepository searchRequestRepository,
        ChartSearchResultSetRepository resultSetRepository,
        ChatThreadRepository threadRepository,
        ChartSearchStreamService streamService,
        ChatAttachmentStorage attachmentStorage,
        SearchEngineClient searchEngineClient,
        ObjectMapper objectMapper
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.resultSetRepository = resultSetRepository;
        this.threadRepository = threadRepository;
        this.streamService = streamService;
        this.attachmentStorage = attachmentStorage;
        this.searchEngineClient = searchEngineClient;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void completeWithSearchEngine(Long searchRequestId) {
        ChartSearchRequest request = searchRequestRepository.findById(searchRequestId)
            .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
        if (request.getStatus() != ChartSearchRequestStatus.RUNNING) {
            return;
        }

        SearchEngineSearchResponse response = searchEngineClient.search(request, imageContent(request));
        if (response == null) {
            throw new IllegalStateException("Search engine response was empty.");
        }
        if ("needs_clarification".equals(response.status())) {
            completeWithNeedsInput(request, response);
            return;
        }
        if (!"ok".equals(response.status())) {
            throw new IllegalStateException("Search engine returned status: " + response.status());
        }

        int resultCount = response.results() == null ? 0 : response.results().size();
        Map<String, Object> summary = summary(response, resultCount);
        Map<String, Object> resultSetJson = resultSet(response, resultCount, summary);

        resultSetRepository.findBySearchRequestId(request.getId())
            .ifPresentOrElse(
                resultSet -> resultSet.replaceResults(resultCount, summary, resultSetJson),
                () -> resultSetRepository.save(new ChartSearchResultSet(request, resultCount, summary, resultSetJson))
            );

        request.attachAnalysisData(null, null, queryFeature(response));
        String message = "Found " + resultCount + " similar historical chart windows.";
        Map<String, Object> assistantContentJson = ChartSearchAssistantContent.succeeded(request, message, resultSetJson);
        ChatMessage assistantMessage = request.getAssistantMessage();
        assistantMessage.replaceContent(message, assistantContentJson);
        request.markSucceeded(assistantMessage);
        updateThreadPreview(request.getThread(), message, assistantMessage.getCreatedAt());
        publishAfterCommit(request, assistantMessage, assistantContentJson);
    }

    private StoredChatAttachmentContent imageContent(ChartSearchRequest request) {
        ChatAttachment attachment = request.getImageAttachment();
        return attachmentStorage.load(
            attachment.getStorageProvider(),
            attachment.getStorageKey(),
            attachment.getMimeType(),
            attachment.getFileSizeBytes()
        );
    }

    private void completeWithNeedsInput(ChartSearchRequest request, SearchEngineSearchResponse response) {
        String errorCode = "SEARCH_NEEDS_INPUT";
        String errorMessage = "Search needs additional chart metadata.";
        Map<String, Object> assistantContentJson = ChartSearchAssistantContent.needsInput(
            request,
            errorMessage,
            errorCode,
            missingFieldsMessage(response)
        );
        ChatMessage assistantMessage = request.getAssistantMessage();
        assistantMessage.replaceContent(errorMessage, assistantContentJson);
        request.markNeedsInput(errorCode, missingFieldsMessage(response));
        updateThreadPreview(request.getThread(), errorMessage, assistantMessage.getCreatedAt());
        publishAfterCommit(request, assistantMessage, assistantContentJson);
    }

    private String missingFieldsMessage(SearchEngineSearchResponse response) {
        if (response.missingFields() == null || response.missingFields().isEmpty()) {
            return "Missing chart metadata.";
        }
        return "Missing chart metadata: " + String.join(", ", response.missingFields());
    }

    private Map<String, Object> summary(SearchEngineSearchResponse response, int resultCount) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("status", response.status());
        summary.put("requestId", response.requestId());
        summary.put("searchProfile", response.searchProfile());
        summary.put("querySource", response.querySource());
        summary.put("resultCount", resultCount);
        summary.put("topScore", topScore(response));
        summary.put("searchOptions", toMap(response.searchOptions()));
        summary.put("warnings", toJsonValue(response.warnings()));
        summary.put("missingFields", toJsonValue(response.missingFields()));
        return summary;
    }

    private Map<String, Object> resultSet(
        SearchEngineSearchResponse response,
        int resultCount,
        Map<String, Object> summary
    ) {
        Map<String, Object> resultSet = new LinkedHashMap<>();
        resultSet.put("searchProfile", response.searchProfile());
        resultSet.put("resultCount", resultCount);
        resultSet.put("chartPreviewLimit", CHART_PREVIEW_LIMIT);
        resultSet.put("query", toMap(response.query()));
        resultSet.put("searchOptions", toMap(response.searchOptions()));
        resultSet.put("warnings", toJsonValue(response.warnings()));
        resultSet.put("missingFields", toJsonValue(response.missingFields()));
        resultSet.put("results", toJsonValue(response.results()));
        resultSet.put("summary", summary);
        return resultSet;
    }

    private Map<String, Object> queryFeature(SearchEngineSearchResponse response) {
        Map<String, Object> queryFeature = new LinkedHashMap<>();
        queryFeature.put("querySource", response.querySource());
        queryFeature.put("query", toMap(response.query()));
        queryFeature.put("searchOptions", toMap(response.searchOptions()));
        queryFeature.put("warnings", toJsonValue(response.warnings()));
        queryFeature.put("missingFields", toJsonValue(response.missingFields()));
        return queryFeature;
    }

    private Double topScore(SearchEngineSearchResponse response) {
        if (response.results() == null || response.results().isEmpty()) {
            return null;
        }
        return response.results().get(0).score();
    }

    private Map<String, Object> toMap(Object value) {
        if (value == null) {
            return Map.of();
        }
        return objectMapper.convertValue(value, MAP_TYPE);
    }

    private Object toJsonValue(Object value) {
        if (value == null) {
            return null;
        }
        return objectMapper.convertValue(value, OBJECT_TYPE);
    }

    @Transactional
    public void fail(Long searchRequestId, String errorCode, String errorMessage) {
        searchRequestRepository.findById(searchRequestId).ifPresent(request -> {
            ChatMessage assistantMessage = request.getAssistantMessage();
            String message = "Search failed.";
            Map<String, Object> assistantContentJson = ChartSearchAssistantContent.failed(
                request,
                message,
                errorCode,
                errorMessage
            );
            assistantMessage.replaceContent(message, assistantContentJson);
            request.markFailed(errorCode, errorMessage);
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

}
