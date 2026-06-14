package wcwdfu.weasel.search.service;

import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.domain.ChartSearchResultSet;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.search.infra.ChartSearchResultSetRepository;

@Service
public class ChartSearchJobService {

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChartSearchResultSetRepository resultSetRepository;
    private final ChatThreadRepository threadRepository;
    private final ChartSearchStreamService streamService;
    private final MockChartSearchResultFactory mockResultFactory;

    public ChartSearchJobService(
        ChartSearchRequestRepository searchRequestRepository,
        ChartSearchResultSetRepository resultSetRepository,
        ChatThreadRepository threadRepository,
        ChartSearchStreamService streamService,
        MockChartSearchResultFactory mockResultFactory
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.resultSetRepository = resultSetRepository;
        this.threadRepository = threadRepository;
        this.streamService = streamService;
        this.mockResultFactory = mockResultFactory;
    }

    @Transactional
    public void completeWithMockResults(Long searchRequestId) {
        ChartSearchRequest request = searchRequestRepository.findById(searchRequestId)
            .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
        if (request.getStatus() != ChartSearchRequestStatus.RUNNING) {
            return;
        }

        Map<String, Object> resultSetJson = mockResultFactory.create(request);
        Map<String, Object> summary = mapValue(resultSetJson.get("summary"));
        int resultCount = intValue(resultSetJson.get("resultCount"));

        resultSetRepository.findBySearchRequestId(request.getId())
            .ifPresentOrElse(
                resultSet -> resultSet.replaceResults(resultCount, summary, resultSetJson),
                () -> resultSetRepository.save(new ChartSearchResultSet(request, resultCount, summary, resultSetJson))
            );

        String message = "Found " + resultCount + " similar historical chart windows.";
        Map<String, Object> assistantContentJson = ChartSearchAssistantContent.succeeded(request, message, resultSetJson);
        ChatMessage assistantMessage = request.getAssistantMessage();
        assistantMessage.replaceContent(message, assistantContentJson);
        request.markSucceeded(assistantMessage);
        updateThreadPreview(request.getThread(), message, assistantMessage.getCreatedAt());
        publishAfterCommit(request, assistantMessage, assistantContentJson);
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

    private Map<String, Object> mapValue(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() instanceof String key) {
                result.put(key, entry.getValue());
            }
        }
        return result;
    }

    private int intValue(Object value) {
        return ((Number) value).intValue();
    }

}
