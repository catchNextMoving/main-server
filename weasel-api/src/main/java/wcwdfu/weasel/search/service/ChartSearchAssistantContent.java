package wcwdfu.weasel.search.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;

final class ChartSearchAssistantContent {

    private ChartSearchAssistantContent() {
    }

    static Map<String, Object> running(ChartSearchRequest request, String message) {
        return base(request, "RUNNING", message, null);
    }

    static Map<String, Object> succeeded(
        ChartSearchRequest request,
        String message,
        Map<String, Object> resultSetJson
    ) {
        return base(request, "SUCCEEDED", message, resultSetJson);
    }

    static Map<String, Object> failed(ChartSearchRequest request, ChartSearchErrorCode errorCode) {
        Map<String, Object> json = base(request, "FAILED", null, null);
        json.put("errorCode", errorCode.name());
        return json;
    }

    static String publicErrorMessage(ChartSearchRequest request) {
        return switch (request.getStatus()) {
            case FAILED, NEEDS_INPUT -> null;
            default -> request.getErrorMessage();
        };
    }

    static Map<String, Object> needsInput(
        ChartSearchRequest request,
        String errorCode,
        List<String> missingFields,
        List<Map<String, Object>> warnings
    ) {
        Map<String, Object> json = base(request, "NEEDS_INPUT", null, null);
        json.put("errorCode", errorCode);
        json.put("warnings", warnings);
        json.put("missingFields", missingFields);
        return json;
    }

    private static Map<String, Object> base(
        ChartSearchRequest request,
        String status,
        String message,
        Map<String, Object> resultSetJson
    ) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("requestId", request.getId());
        json.put("status", status);
        json.put("stage", request.getStage() == null ? null : request.getStage().name());
        json.put("message", message);
        json.put("requestedResultLimit", request.getResultLimit());
        json.put("requestedResultOffset", request.getResultOffset());
        json.put("searchEngineVersion", request.getSearchEngineId());
        json.put("inputPattern", request.getInputPatternJson());
        json.put("resultSet", resultSetJson);
        return json;
    }
}
