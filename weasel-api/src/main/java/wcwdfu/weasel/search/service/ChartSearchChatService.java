package wcwdfu.weasel.search.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.infra.ChatMessageRepository;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchMarketScope;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Service
public class ChartSearchChatService {

    private static final int DEFAULT_RESULT_LIMIT = 20;
    private static final int DEFAULT_RESULT_OFFSET = 0;

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChatMessageRepository messageRepository;
    private final ChartSearchJobLauncher jobLauncher;
    private final ChartSearchStreamService streamService;

    public ChartSearchChatService(
        ChartSearchRequestRepository searchRequestRepository,
        ChatMessageRepository messageRepository,
        ChartSearchJobLauncher jobLauncher,
        ChartSearchStreamService streamService
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.messageRepository = messageRepository;
        this.jobLauncher = jobLauncher;
        this.streamService = streamService;
    }

    public ChatMessage createAssistantMessageIfSearch(
        UserAccount user,
        ChatThread thread,
        ChatMessage userMessage,
        String prompt,
        Map<String, Object> userContentJson,
        List<ChatAttachment> attachments
    ) {
        if (attachments == null || attachments.isEmpty()) {
            return null;
        }

        SearchSettings settings = SearchSettings.from(userContentJson);
        ChartSearchRequest searchRequest = searchRequestRepository.saveAndFlush(new ChartSearchRequest(
            user,
            thread,
            userMessage,
            attachments.get(0),
            searchMode(prompt),
            null,
            settings.assetScope(),
            settings.instrumentTypeScope(),
            settings.timeframeMode(),
            null,
            settings.symbolMode(),
            null,
            blankToNull(prompt),
            settings.resultLimit(),
            settings.resultOffset(),
            settings.toJson()
        ));
        searchRequest.markRunning();

        String message = "Searching similar historical chart windows.";
        Map<String, Object> assistantContentJson = new LinkedHashMap<>();
        assistantContentJson.put("requestId", searchRequest.getId());
        assistantContentJson.put("status", "RUNNING");
        assistantContentJson.put("message", message);
        assistantContentJson.put("requestedResultLimit", settings.resultLimit());
        assistantContentJson.put("requestedResultOffset", settings.resultOffset());
        assistantContentJson.put("resultSet", null);

        ChatMessage assistantMessage = messageRepository.saveAndFlush(new ChatMessage(
            thread,
            null,
            ChatMessageRole.ASSISTANT,
            message,
            assistantContentJson
        ));
        searchRequest.attachAssistantMessage(assistantMessage);
        searchRequestRepository.flush();
        ChartSearchStreamEvent event = streamEvent(searchRequest, assistantMessage, assistantContentJson, null);
        afterCommit(() -> {
            streamService.publish(user.getId(), thread.getId(), event);
            jobLauncher.launch(searchRequest.getId());
        });
        return assistantMessage;
    }

    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private ChartSearchStreamEvent streamEvent(
        ChartSearchRequest searchRequest,
        ChatMessage assistantMessage,
        Map<String, Object> assistantContentJson,
        Long completedAt
    ) {
        return new ChartSearchStreamEvent(
            searchRequest.getId(),
            searchRequest.getThread().getId(),
            searchRequest.getUserMessage().getId(),
            assistantMessage.getId(),
            searchRequest.getStatus().name(),
            assistantContentJson,
            completedAt
        );
    }

    private ChartSearchMode searchMode(String prompt) {
        return blankToNull(prompt) == null ? ChartSearchMode.IMAGE_ONLY : ChartSearchMode.IMAGE_WITH_PROMPT;
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private record SearchSettings(
        int resultLimit,
        int resultOffset,
        ChartSearchTimeframeMode timeframeMode,
        ChartSearchSymbolMode symbolMode,
        ChartSearchAssetScope assetScope,
        ChartSearchInstrumentTypeScope instrumentTypeScope
    ) {

        static SearchSettings from(Map<String, Object> contentJson) {
            Map<String, Object> preferences = mapValue(value(contentJson, "searchPreferences"));
            int resultLimit = resultLimit(contentJson);
            int resultOffset = intValue(value(contentJson, "resultOffset"), DEFAULT_RESULT_OFFSET, "resultOffset");
            return new SearchSettings(
                resultLimit,
                resultOffset,
                timeframeMode(stringValue(preferences.get("timeframeMode"), "ANY_TIMEFRAME")),
                symbolMode(stringValue(preferences.get("symbolMode"), "ANY_SYMBOL")),
                assetScope(stringValue(preferences.get("assetScope"), "SAME_ASSET_CLASS")),
                instrumentTypeScope(stringValue(preferences.get("instrumentTypeScope"), "ANY"))
            );
        }

        Map<String, Object> toJson() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("resultLimit", resultLimit);
            json.put("resultOffset", resultOffset);
            json.put("timeframeMode", timeframeMode.name());
            json.put("symbolMode", symbolMode.name());
            json.put("assetScope", assetScope.name());
            json.put("instrumentTypeScope", instrumentTypeScope.name());
            return json;
        }

        private static int resultLimit(Map<String, Object> contentJson) {
            Object value = value(contentJson, "resultLimit");
            if (contentJson != null && contentJson.containsKey("resultLimit") && value == null) {
                throw invalidSearchPreference("resultLimit must be 10, 20, or 30.", "resultLimit", value);
            }
            int limit = intValue(value, DEFAULT_RESULT_LIMIT, "resultLimit");
            if (limit != 10 && limit != 20 && limit != 30) {
                throw invalidSearchPreference("resultLimit must be 10, 20, or 30.", "resultLimit", value);
            }
            return limit;
        }

        private static ChartSearchTimeframeMode timeframeMode(String value) {
            return switch (normalize(value)) {
                case "EXACT_TIMEFRAME" -> ChartSearchTimeframeMode.EXACT_TIMEFRAME;
                case "SAME_TIME_UNIT" -> ChartSearchTimeframeMode.SAME_TIME_UNIT;
                case "ANY_TIMEFRAME" -> ChartSearchTimeframeMode.ANY_TIMEFRAME;
                default -> throw invalidSearchPreference("Unsupported timeframeMode.", "timeframeMode", value);
            };
        }

        private static ChartSearchSymbolMode symbolMode(String value) {
            return switch (normalize(value)) {
                case "SAME_SYMBOL_ONLY" -> ChartSearchSymbolMode.SAME_SYMBOL_ONLY;
                case "ANY_SYMBOL" -> ChartSearchSymbolMode.ANY_SYMBOL;
                default -> throw invalidSearchPreference("Unsupported symbolMode.", "symbolMode", value);
            };
        }

        private static ChartSearchAssetScope assetScope(String value) {
            return switch (normalize(value)) {
                case "SAME_ASSET_CLASS" -> ChartSearchAssetScope.SAME_ASSET_CLASS;
                case "ANY_ASSET_CLASS" -> ChartSearchAssetScope.ANY_ASSET_CLASS;
                default -> throw invalidSearchPreference("Unsupported assetScope.", "assetScope", value);
            };
        }

        private static ChartSearchInstrumentTypeScope instrumentTypeScope(String value) {
            return switch (normalize(value)) {
                case "SAME_INSTRUMENT_TYPE" -> ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE;
                case "ANY" -> ChartSearchInstrumentTypeScope.ANY;
                default -> throw invalidSearchPreference(
                    "Unsupported instrumentTypeScope.",
                    "instrumentTypeScope",
                    value
                );
            };
        }

        private static Object value(Map<String, Object> contentJson, String key) {
            return contentJson == null ? null : contentJson.get(key);
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> mapValue(Object value) {
            if (value == null) {
                return Map.of();
            }
            if (value instanceof Map<?, ?> map) {
                return (Map<String, Object>) map;
            }
            throw invalidSearchPreference("searchPreferences must be a JSON object.", "searchPreferences", value);
        }

        private static String stringValue(Object value, String defaultValue) {
            if (value == null) {
                return defaultValue;
            }
            if (value instanceof String stringValue && !stringValue.isBlank()) {
                return stringValue;
            }
            throw invalidSearchPreference("Search preference must be a string.", "searchPreferences", value);
        }

        private static Integer nullableIntValue(Object value, Integer defaultValue, String field) {
            if (value == null) {
                return defaultValue;
            }
            if (value instanceof Number number) {
                return number.intValue();
            }
            throw invalidSearchPreference(field + " must be a number or null.", field, value);
        }

        private static int intValue(Object value, int defaultValue, String field) {
            Integer nullable = nullableIntValue(value, defaultValue, field);
            if (nullable < 0) {
                throw invalidSearchPreference(field + " must be greater than or equal to zero.", field, value);
            }
            return nullable;
        }

        private static String normalize(String value) {
            return value.trim().toUpperCase(Locale.ROOT);
        }

        private static ChatApiException invalidSearchPreference(String message, String field, Object value) {
            return new ChatApiException(
                HttpStatus.BAD_REQUEST,
                "CHAT_SEARCH_INVALID_PREFERENCE",
                message,
                Map.of("field", field, "value", String.valueOf(value))
            );
        }
    }
}
