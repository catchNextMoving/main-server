package wcwdfu.weasel.search.service;

import java.time.Instant;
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

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChartSearchResultSetRepository resultSetRepository;
    private final ChatThreadRepository threadRepository;
    private final ChartSearchStreamService streamService;
    private final ChatAttachmentStorage attachmentStorage;
    private final SearchEngineClient searchEngineClient;

    public ChartSearchJobService(
        ChartSearchRequestRepository searchRequestRepository,
        ChartSearchResultSetRepository resultSetRepository,
        ChatThreadRepository threadRepository,
        ChartSearchStreamService streamService,
        ChatAttachmentStorage attachmentStorage,
        SearchEngineClient searchEngineClient
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.resultSetRepository = resultSetRepository;
        this.threadRepository = threadRepository;
        this.streamService = streamService;
        this.attachmentStorage = attachmentStorage;
        this.searchEngineClient = searchEngineClient;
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
        if (!"ok".equals(response.status()) && !"not_found".equals(response.status())) {
            throw new IllegalStateException("Search engine returned status: " + response.status());
        }

        int resultCount = response.results() == null ? 0 : response.results().size();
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
