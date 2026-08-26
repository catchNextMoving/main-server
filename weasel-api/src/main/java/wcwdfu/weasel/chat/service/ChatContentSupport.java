package wcwdfu.weasel.chat.service;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;

@Component
public class ChatContentSupport {

    private static final int MAX_TITLE_LENGTH = 120;
    private static final int MAX_PREVIEW_LENGTH = 200;
    private static final int MAX_CONTENT_LENGTH = 20_000;

    private final ObjectMapper objectMapper;

    public ChatContentSupport(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String normalizeTitle(String requestedTitle, String initialMessage) {
        String title = blankToNull(requestedTitle);
        if (title == null) {
            title = initialMessage.isBlank() ? "New chat" : initialMessage;
        }
        return truncate(title.replaceAll("\\s+", " ").trim(), MAX_TITLE_LENGTH);
    }

    public String normalizeEditableTitle(String requestedTitle) {
        String title = blankToNull(requestedTitle);
        if (title == null) {
            throw invalidRequest("title is required.", Map.of("parameter", "title"));
        }
        String normalized = title.replaceAll("\\s+", " ").trim();
        if (codePointLength(normalized) > MAX_TITLE_LENGTH) {
            throw invalidRequest("Chat thread title is too long.", Map.of("maxLength", MAX_TITLE_LENGTH));
        }
        return normalized;
    }

    public String normalizeContent(String content) {
        String normalized = content == null ? "" : content.trim();
        if (codePointLength(normalized) > MAX_CONTENT_LENGTH) {
            throw invalidRequest("Message content is too long.", Map.of("maxLength", MAX_CONTENT_LENGTH));
        }
        return normalized;
    }

    public String preview(String content, List<StoredChatAttachment> attachments) {
        if (!content.isBlank()) {
            return truncate(content.replaceAll("\\s+", " ").trim(), MAX_PREVIEW_LENGTH);
        }
        if (!attachments.isEmpty()) {
            return "[image]";
        }
        return null;
    }

    public List<MultipartFile> images(List<MultipartFile> images) {
        if (images == null) {
            return List.of();
        }
        return images.stream()
            .filter(file -> file != null && !file.isEmpty())
            .toList();
    }

    public Map<String, Object> parseJson(String json, String name) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception exception) {
            throw invalidRequest("Invalid JSON field.", Map.of("parameter", name));
        }
    }

    public Instant messageCreatedAt(ChatMessage message) {
        return message.getCreatedAt() == null ? Instant.now() : message.getCreatedAt();
    }

    private String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private String truncate(String value, int maxLength) {
        if (codePointLength(value) <= maxLength) return value;
        return value.substring(0, value.offsetByCodePoints(0, maxLength));
    }

    private int codePointLength(String value) {
        return value.codePointCount(0, value.length());
    }

    private ChatApiException invalidRequest(String message, Map<String, Object> details) {
        return new ChatApiException(HttpStatus.BAD_REQUEST, "CHAT_INVALID_REQUEST", message, details);
    }
}
