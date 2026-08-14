package wcwdfu.weasel.community.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;

public final class CommunityTraceIds {
    public static final String ATTRIBUTE = CommunityTraceIds.class.getName() + ".traceId";

    private CommunityTraceIds() {}

    public static String resolve(HttpServletRequest request) {
        Object existing = request.getAttribute(ATTRIBUTE);
        if (existing instanceof String value && !value.isBlank()) return value;
        String header = request.getHeader("X-Request-Id");
        String traceId = header == null || header.isBlank() ? UUID.randomUUID().toString() : header.trim();
        request.setAttribute(ATTRIBUTE, traceId);
        return traceId;
    }
}
