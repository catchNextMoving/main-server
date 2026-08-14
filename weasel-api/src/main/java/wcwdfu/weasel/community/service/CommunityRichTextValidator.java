package wcwdfu.weasel.community.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.community.api.response.CommunityFieldError;

@Component
public class CommunityRichTextValidator {
    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_DOCUMENT_BYTES = 262_144;
    public static final int MAX_TEXT_LENGTH = 10_000;
    public static final int MAX_NODES = 2_000;
    public static final int MAX_DEPTH = 20;
    public static final int MAX_TABLE_ROWS = 50;
    public static final int MAX_TABLE_COLUMNS = 20;

    private static final Set<String> BLOCK_NODES = Set.of(
        "paragraph", "heading", "bulletList", "orderedList", "blockquote",
        "horizontalRule", "table", "image"
    );
    private static final Set<String> INLINE_NODES = Set.of("text", "image");
    private static final Set<String> MARKS_WITHOUT_ATTRS = Set.of("bold", "italic", "underline", "strike");
    private static final Set<String> FONT_SIZES = Set.of(
        "12px", "14px", "16px", "18px", "20px", "24px", "28px", "32px"
    );
    private static final Set<String> COLORS = Set.of(
        "#000000", "#374151", "#6b7280", "#ffffff", "#dc2626", "#ea580c",
        "#ca8a04", "#16a34a", "#2563eb", "#7c3aed", "#db2777"
    );
    private static final Set<String> BACKGROUND_COLORS = Set.of(
        "#fef2f2", "#fff7ed", "#fefce8", "#f0fdf4", "#eff6ff", "#f5f3ff",
        "#fdf2f8", "#f3f4f6", "#ffffff"
    );
    private static final Set<String> TEXT_ALIGNMENTS = Set.of("left", "center", "right", "justify");
    private static final int MIN_IMAGE_WIDTH = 80;
    private static final int MAX_IMAGE_WIDTH = 1_600;
    private static final int MIN_IMAGE_HEIGHT = 60;
    private static final int MAX_IMAGE_HEIGHT = 1_200;

    private final ObjectMapper objectMapper;

    public CommunityRichTextValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public ValidatedRichText validate(
        String fieldPrefix,
        String titleValue,
        JsonNode document,
        Integer schemaVersion
    ) {
        String title = titleValue == null ? "" : titleValue.trim();
        if (title.isEmpty() || title.length() > 160) {
            throw invalid(path(fieldPrefix, "title"), "제목은 1~160자여야 합니다.");
        }
        if (schemaVersion == null || schemaVersion != SCHEMA_VERSION) {
            throw invalid(
                path(fieldPrefix, "contentSchemaVersion"),
                "지원하는 본문 스키마 버전은 1입니다."
            );
        }
        if (document == null || !document.isObject()) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문은 JSON 객체여야 합니다.");
        }
        int bytes;
        try {
            bytes = objectMapper.writeValueAsString(document).getBytes(StandardCharsets.UTF_8).length;
        } catch (Exception exception) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문 JSON을 읽을 수 없습니다.");
        }
        if (bytes > MAX_DOCUMENT_BYTES) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문 JSON은 256KiB 이하여야 합니다.");
        }

        ValidationState state = new ValidationState(path(fieldPrefix, "contentDocument"));
        validateDocument(document, state);
        String contentText = state.text.toString().strip();
        if (contentText.length() > MAX_TEXT_LENGTH) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문의 일반 텍스트는 10,000자 이하여야 합니다.");
        }
        if (contentText.isEmpty() && state.attachmentIds.isEmpty()) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문 텍스트 또는 이미지가 필요합니다.");
        }
        return new ValidatedRichText(
            title,
            document.deepCopy(),
            contentText,
            SCHEMA_VERSION,
            Set.copyOf(state.attachmentIds)
        );
    }

    private void validateDocument(JsonNode document, ValidationState state) {
        requireOnly(document, state.path, Set.of("type", "content"));
        requireTextValue(document, "type", "doc", state.path);
        JsonNode content = requiredArray(document, "content", state.path);
        if (content.isEmpty()) throw invalid(state.path + ".content", "본문 노드가 필요합니다.");
        for (int index = 0; index < content.size(); index++) {
            validateNode(content.get(index), state, 1, BLOCK_NODES, state.path + ".content[" + index + "]");
        }
    }

    private void validateNode(
        JsonNode node,
        ValidationState state,
        int depth,
        Set<String> allowedTypes,
        String path
    ) {
        if (!node.isObject()) throw invalid(path, "노드는 JSON 객체여야 합니다.");
        if (depth > MAX_DEPTH) throw invalid(path, "본문 중첩 깊이는 20 이하여야 합니다.");
        state.nodeCount++;
        if (state.nodeCount > MAX_NODES) throw invalid(path, "본문 노드는 2,000개 이하여야 합니다.");
        String type = requiredText(node, "type", path);
        if (!allowedTypes.contains(type)) throw invalid(path + ".type", "허용되지 않은 노드입니다: " + type);

        switch (type) {
            case "text" -> validateText(node, state, path);
            case "paragraph" -> validateTextBlock(node, state, depth, path, false);
            case "heading" -> validateTextBlock(node, state, depth, path, true);
            case "image" -> validateImage(node, state, path);
            case "bulletList" -> validateList(node, state, depth, path, false);
            case "orderedList" -> validateList(node, state, depth, path, true);
            case "listItem" -> validateContainer(node, state, depth, path, BLOCK_NODES, true);
            case "blockquote" -> validateContainer(node, state, depth, path, BLOCK_NODES, true);
            case "horizontalRule" -> {
                requireOnly(node, path, Set.of("type"));
                appendSeparator(state.text);
            }
            case "table" -> validateTable(node, state, depth, path);
            case "tableRow" -> validateTableRow(node, state, depth, path);
            case "tableHeader", "tableCell" -> validateContainer(node, state, depth, path, BLOCK_NODES, true);
            default -> throw invalid(path + ".type", "허용되지 않은 노드입니다: " + type);
        }
    }

    private void validateText(JsonNode node, ValidationState state, String path) {
        requireOnly(node, path, Set.of("type", "text", "marks"));
        String text = requiredText(node, "text", path);
        if (text.isEmpty()) throw invalid(path + ".text", "빈 텍스트 노드는 허용하지 않습니다.");
        JsonNode marks = node.get("marks");
        if (marks != null) validateMarks(marks, path + ".marks");
        state.text.append(text);
        if (state.text.length() > MAX_TEXT_LENGTH) {
            throw invalid(state.path + ".contentDocument", "본문의 일반 텍스트는 10,000자 이하여야 합니다.");
        }
    }

    private void validateTextBlock(
        JsonNode node,
        ValidationState state,
        int depth,
        String path,
        boolean heading
    ) {
        requireOnly(node, path, Set.of("type", "attrs", "content"));
        JsonNode attrs = node.get("attrs");
        if (heading) {
            if (attrs == null || !attrs.isObject()) throw invalid(path + ".attrs", "heading attrs가 필요합니다.");
            requireOnly(attrs, path + ".attrs", Set.of("level", "textAlign"));
            int level = requiredInt(attrs, "level", path + ".attrs");
            if (level < 1 || level > 6) throw invalid(path + ".attrs.level", "heading level은 1~6이어야 합니다.");
            validateOptionalTextAlign(attrs, path + ".attrs");
        } else if (attrs != null) {
            if (!attrs.isObject()) throw invalid(path + ".attrs", "attrs는 객체여야 합니다.");
            requireOnly(attrs, path + ".attrs", Set.of("textAlign"));
            validateOptionalTextAlign(attrs, path + ".attrs");
        }
        JsonNode content = node.get("content");
        if (content != null) {
            if (!content.isArray()) throw invalid(path + ".content", "content는 배열이어야 합니다.");
            for (int index = 0; index < content.size(); index++) {
                validateNode(content.get(index), state, depth + 1, INLINE_NODES, path + ".content[" + index + "]");
            }
        }
        appendSeparator(state.text);
    }

    private void validateImage(JsonNode node, ValidationState state, String path) {
        requireOnly(node, path, Set.of("type", "attrs"));
        JsonNode attrs = node.get("attrs");
        if (attrs == null || !attrs.isObject()) throw invalid(path + ".attrs", "image attrs가 필요합니다.");
        requireOnly(attrs, path + ".attrs", Set.of("attachmentId", "alt", "title", "width", "height"));
        String attachmentId = requiredText(attrs, "attachmentId", path + ".attrs");
        try {
            state.attachmentIds.add(UUID.fromString(attachmentId));
        } catch (Exception exception) {
            throw invalid(path + ".attrs.attachmentId", "올바른 첨부 UUID가 아닙니다.");
        }
        validateOptionalShortText(attrs, "alt", 300, path + ".attrs");
        validateOptionalShortText(attrs, "title", 300, path + ".attrs");
        if ((attrs.get("width") == null) != (attrs.get("height") == null)) {
            throw invalid(path + ".attrs", "이미지 width와 height는 함께 입력해야 합니다.");
        }
        validateOptionalImageDimension(attrs, "width", MIN_IMAGE_WIDTH, MAX_IMAGE_WIDTH, path + ".attrs");
        validateOptionalImageDimension(attrs, "height", MIN_IMAGE_HEIGHT, MAX_IMAGE_HEIGHT, path + ".attrs");
    }

    private void validateList(
        JsonNode node,
        ValidationState state,
        int depth,
        String path,
        boolean ordered
    ) {
        requireOnly(node, path, ordered ? Set.of("type", "attrs", "content") : Set.of("type", "content"));
        if (ordered) {
            JsonNode attrs = node.get("attrs");
            if (attrs != null) {
                if (!attrs.isObject()) throw invalid(path + ".attrs", "attrs는 객체여야 합니다.");
                requireOnly(attrs, path + ".attrs", Set.of("start"));
                JsonNode start = attrs.get("start");
                if (start != null && (!start.isIntegralNumber() || !start.canConvertToInt()
                    || start.intValue() < 1 || start.intValue() > 999)) {
                    throw invalid(path + ".attrs.start", "목록 시작 번호는 1~999여야 합니다.");
                }
            }
        }
        JsonNode content = requiredArray(node, "content", path);
        if (content.isEmpty()) throw invalid(path + ".content", "목록 항목이 필요합니다.");
        for (int index = 0; index < content.size(); index++) {
            validateNode(content.get(index), state, depth + 1, Set.of("listItem"), path + ".content[" + index + "]");
        }
        appendSeparator(state.text);
    }

    private void validateContainer(
        JsonNode node,
        ValidationState state,
        int depth,
        String path,
        Set<String> allowedChildren,
        boolean requireContent
    ) {
        requireOnly(node, path, Set.of("type", "content"));
        JsonNode content = requireContent ? requiredArray(node, "content", path) : node.get("content");
        if (content == null) return;
        if (content.isEmpty() && requireContent) throw invalid(path + ".content", "하위 노드가 필요합니다.");
        for (int index = 0; index < content.size(); index++) {
            validateNode(content.get(index), state, depth + 1, allowedChildren, path + ".content[" + index + "]");
        }
        appendSeparator(state.text);
    }

    private void validateTable(JsonNode node, ValidationState state, int depth, String path) {
        requireOnly(node, path, Set.of("type", "content"));
        JsonNode rows = requiredArray(node, "content", path);
        if (rows.isEmpty() || rows.size() > MAX_TABLE_ROWS) {
            throw invalid(path + ".content", "표는 1~50행이어야 합니다.");
        }
        for (int index = 0; index < rows.size(); index++) {
            validateNode(rows.get(index), state, depth + 1, Set.of("tableRow"), path + ".content[" + index + "]");
        }
        appendSeparator(state.text);
    }

    private void validateTableRow(JsonNode node, ValidationState state, int depth, String path) {
        requireOnly(node, path, Set.of("type", "content"));
        JsonNode cells = requiredArray(node, "content", path);
        if (cells.isEmpty() || cells.size() > MAX_TABLE_COLUMNS) {
            throw invalid(path + ".content", "표는 행마다 1~20열이어야 합니다.");
        }
        for (int index = 0; index < cells.size(); index++) {
            validateNode(
                cells.get(index), state, depth + 1, Set.of("tableHeader", "tableCell"),
                path + ".content[" + index + "]"
            );
        }
        appendSeparator(state.text);
    }

    private void validateMarks(JsonNode marks, String path) {
        if (!marks.isArray()) throw invalid(path, "marks는 배열이어야 합니다.");
        Set<String> seen = new HashSet<>();
        for (int index = 0; index < marks.size(); index++) {
            JsonNode mark = marks.get(index);
            String markPath = path + "[" + index + "]";
            if (!mark.isObject()) throw invalid(markPath, "mark는 객체여야 합니다.");
            String type = requiredText(mark, "type", markPath);
            if (!seen.add(type)) throw invalid(markPath + ".type", "같은 mark를 중복 적용할 수 없습니다.");
            if (MARKS_WITHOUT_ATTRS.contains(type)) {
                requireOnly(mark, markPath, Set.of("type"));
                continue;
            }
            requireOnly(mark, markPath, Set.of("type", "attrs"));
            JsonNode attrs = mark.get("attrs");
            if (attrs == null || !attrs.isObject()) throw invalid(markPath + ".attrs", "mark attrs가 필요합니다.");
            switch (type) {
                case "fontSize" -> validateAllowedAttr(attrs, "size", FONT_SIZES, markPath + ".attrs");
                case "textColor" -> validateAllowedAttr(attrs, "color", COLORS, markPath + ".attrs");
                case "backgroundColor" -> validateAllowedAttr(
                    attrs, "color", BACKGROUND_COLORS, markPath + ".attrs"
                );
                case "link" -> validateLink(attrs, markPath + ".attrs");
                default -> throw invalid(markPath + ".type", "허용되지 않은 mark입니다: " + type);
            }
        }
    }

    private void validateAllowedAttr(JsonNode attrs, String key, Set<String> allowed, String path) {
        requireOnly(attrs, path, Set.of(key));
        String value = requiredText(attrs, key, path);
        if (!allowed.contains(value)) throw invalid(path + "." + key, "허용 목록에 없는 값입니다.");
    }

    private void validateLink(JsonNode attrs, String path) {
        requireOnly(attrs, path, Set.of("href"));
        String href = requiredText(attrs, "href", path);
        if (href.length() > 2_048) throw invalid(path + ".href", "링크는 2,048자 이하여야 합니다.");
        try {
            URI uri = URI.create(href);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                throw new IllegalArgumentException();
            }
        } catch (Exception exception) {
            throw invalid(path + ".href", "http 또는 https 절대 URL만 허용합니다.");
        }
    }

    private void validateOptionalTextAlign(JsonNode attrs, String path) {
        JsonNode align = attrs.get("textAlign");
        if (align == null) return;
        if (!align.isTextual() || !TEXT_ALIGNMENTS.contains(align.textValue())) {
            throw invalid(path + ".textAlign", "정렬은 left, center, right, justify만 허용합니다.");
        }
    }

    private void validateOptionalShortText(JsonNode attrs, String key, int max, String path) {
        JsonNode value = attrs.get(key);
        if (value != null && (!value.isTextual() || value.textValue().length() > max)) {
            throw invalid(path + "." + key, key + "는 " + max + "자 이하 문자열이어야 합니다.");
        }
    }

    private void validateOptionalImageDimension(
        JsonNode attrs,
        String key,
        int minimum,
        int maximum,
        String path
    ) {
        JsonNode value = attrs.get(key);
        if (value != null && (!value.isIntegralNumber() || !value.canConvertToInt()
            || value.intValue() < minimum || value.intValue() > maximum)) {
            throw invalid(path + "." + key, key + "는 " + minimum + "~" + maximum + " 정수여야 합니다.");
        }
    }

    private void requireOnly(JsonNode object, String path, Set<String> allowed) {
        for (String field : object.propertyNames()) {
            if (!allowed.contains(field)) throw invalid(path + "." + field, "허용되지 않은 필드입니다.");
        }
    }

    private JsonNode requiredArray(JsonNode object, String key, String path) {
        JsonNode value = object.get(key);
        if (value == null || !value.isArray()) throw invalid(path + "." + key, key + " 배열이 필요합니다.");
        return value;
    }

    private String requiredText(JsonNode object, String key, String path) {
        JsonNode value = object.get(key);
        if (value == null || !value.isTextual()) throw invalid(path + "." + key, key + " 문자열이 필요합니다.");
        return value.textValue();
    }

    private void requireTextValue(JsonNode object, String key, String expected, String path) {
        if (!expected.equals(requiredText(object, key, path))) {
            throw invalid(path + "." + key, expected + " 값이어야 합니다.");
        }
    }

    private int requiredInt(JsonNode object, String key, String path) {
        JsonNode value = object.get(key);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw invalid(path + "." + key, key + " 정수가 필요합니다.");
        }
        return value.intValue();
    }

    private void appendSeparator(StringBuilder text) {
        if (!text.isEmpty() && text.charAt(text.length() - 1) != '\n') text.append('\n');
    }

    private String path(String prefix, String field) {
        return prefix == null || prefix.isBlank() ? field : prefix + "." + field;
    }

    private CommunityApiException invalid(String field, String reason) {
        return new CommunityApiException(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_RICH_TEXT",
            "게시글 본문 형식을 확인해 주세요.",
            List.of(new CommunityFieldError(field, reason))
        );
    }

    public record ValidatedRichText(
        String title,
        JsonNode contentDocument,
        String contentText,
        int contentSchemaVersion,
        Set<UUID> referencedAttachmentIds
    ) {
    }

    private static final class ValidationState {
        private final String path;
        private final StringBuilder text = new StringBuilder();
        private final Set<UUID> attachmentIds = new HashSet<>();
        private int nodeCount;

        private ValidationState(String field) {
            this.path = field;
        }
    }
}
