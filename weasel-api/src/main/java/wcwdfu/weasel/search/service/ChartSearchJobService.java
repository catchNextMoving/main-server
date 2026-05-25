package wcwdfu.weasel.search.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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

    private static final int CHART_PREVIEW_LIMIT = 4;

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChartSearchResultSetRepository resultSetRepository;
    private final ChatThreadRepository threadRepository;
    private final ChartSearchStreamService streamService;

    public ChartSearchJobService(
        ChartSearchRequestRepository searchRequestRepository,
        ChartSearchResultSetRepository resultSetRepository,
        ChatThreadRepository threadRepository,
        ChartSearchStreamService streamService
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.resultSetRepository = resultSetRepository;
        this.threadRepository = threadRepository;
        this.streamService = streamService;
    }

    @Transactional
    public void completeWithMockResults(Long searchRequestId) {
        ChartSearchRequest request = searchRequestRepository.findById(searchRequestId)
            .orElseThrow(() -> new IllegalArgumentException("Search request was not found."));
        if (request.getStatus() != ChartSearchRequestStatus.RUNNING) {
            return;
        }

        Map<String, Object> resultSetJson = mockResultSet(request);
        Map<String, Object> summary = mapValue(resultSetJson.get("summary"));
        int resultCount = intValue(resultSetJson.get("resultCount"));

        resultSetRepository.findBySearchRequestId(request.getId())
            .ifPresentOrElse(
                resultSet -> resultSet.replaceResults(resultCount, summary, resultSetJson),
                () -> resultSetRepository.save(new ChartSearchResultSet(request, resultCount, summary, resultSetJson))
            );

        String message = "Found " + resultCount + " similar historical chart windows.";
        Map<String, Object> assistantContentJson = assistantContentJson(request, "SUCCEEDED", message, resultSetJson);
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
            Map<String, Object> assistantContentJson = assistantContentJson(request, "FAILED", message, null);
            assistantContentJson.put("errorCode", errorCode);
            assistantContentJson.put("errorMessage", errorMessage);
            assistantMessage.replaceContent(message, assistantContentJson);
            request.markFailed(errorCode, errorMessage);
            updateThreadPreview(request.getThread(), message, assistantMessage.getCreatedAt());
            publishAfterCommit(request, assistantMessage, assistantContentJson);
        });
    }

    private Map<String, Object> mockResultSet(ChartSearchRequest request) {
        List<Map<String, Object>> results = new ArrayList<>();
        int startRank = request.getResultOffset() + 1;
        for (int index = 0; index < request.getResultLimit(); index++) {
            results.add(mockResult(startRank + index, index));
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("topScore", results.isEmpty() ? null : results.get(0).get("similarityScore"));
        summary.put("searchedTimeframes", List.of("1h", "4h"));
        summary.put("searchedMarketScope", "FUTURES_ONLY");
        summary.put("mock", true);

        Map<String, Object> resultSet = new LinkedHashMap<>();
        resultSet.put("resultCount", results.size());
        resultSet.put("chartPreviewLimit", CHART_PREVIEW_LIMIT);
        resultSet.put("results", results);
        resultSet.put("summary", summary);
        return resultSet;
    }

    private Map<String, Object> mockResult(int rank, int index) {
        long highlightStart = Instant.parse("2025-10-09T00:00:00Z").getEpochSecond() + index * 86_400L;
        long highlightEnd = highlightStart + 80L * 3_600L;
        long chartStart = highlightStart - 12L * 3_600L;
        long chartEnd = highlightEnd + 12L * 3_600L;

        Map<String, Object> market = new LinkedHashMap<>();
        market.put("listingId", "binance-perp-btcusdt");
        market.put("exchange", "BINANCE");
        market.put("marketType", "USD_M_FUTURES");
        market.put("market", "futures");
        market.put("symbol", "BTCUSDT");
        market.put("displayName", "BTC/USDT Perp");
        market.put("timeframe", index % 2 == 0 ? "1h" : "4h");

        Map<String, Object> window = new LinkedHashMap<>();
        window.put("startTime", highlightStart);
        window.put("endTime", highlightEnd);
        window.put("windowBars", 80);

        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("afterReturn1", round(-0.0123 + index * 0.0007));
        outcome.put("afterReturn3", round(-0.0312 + index * 0.0011));
        outcome.put("afterReturn7", round(0.0441 - index * 0.0008));
        outcome.put("maxRunup", round(0.0812 - index * 0.0006));
        outcome.put("maxDrawdown", round(-0.0521 + index * 0.0005));

        Map<String, Object> chartTarget = new LinkedHashMap<>();
        chartTarget.put("listingId", market.get("listingId"));
        chartTarget.put("timeframe", market.get("timeframe"));
        chartTarget.put("startTime", chartStart);
        chartTarget.put("endTime", chartEnd);
        chartTarget.put("highlightStartTime", highlightStart);
        chartTarget.put("highlightEndTime", highlightEnd);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rank", rank);
        result.put("similarityScore", round(0.9123 - index * 0.006));
        result.put("distance", round(0.0877 + index * 0.006));
        result.put("market", market);
        result.put("window", window);
        result.put("outcome", outcome);
        result.put("chartTarget", chartTarget);
        result.put("previewFeature", null);
        return result;
    }

    private Map<String, Object> assistantContentJson(
        ChartSearchRequest request,
        String status,
        String message,
        Map<String, Object> resultSetJson
    ) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("requestId", request.getId());
        json.put("status", status);
        json.put("message", message);
        json.put("requestedResultLimit", request.getResultLimit());
        json.put("requestedResultOffset", request.getResultOffset());
        json.put("resultSet", resultSetJson);
        return json;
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

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapValue(Object value) {
        return (Map<String, Object>) value;
    }

    private int intValue(Object value) {
        return ((Number) value).intValue();
    }

    private double round(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }
}
