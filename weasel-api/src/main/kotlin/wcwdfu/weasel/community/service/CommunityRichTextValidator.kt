package wcwdfu.weasel.community.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.HashSet
import java.util.UUID

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.community.api.response.CommunityFieldError
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.*

@Component
class CommunityRichTextValidator(private val objectMapper: ObjectMapper) {
    fun validate(
        fieldPrefix: String?,
        titleValue: String?,
        document: JsonNode?,
        schemaVersion: Int?
    ): ValidatedRichText {
        val title = if (titleValue == null) "" else titleValue.trim { it <= ' ' }
        if (title.isEmpty() || title.length > 160) throw invalid(path(fieldPrefix, "title"), "제목은 1~160자여야 합니다.")
        if (schemaVersion == null || schemaVersion != SCHEMA_VERSION) {
            throw invalid(
                path(fieldPrefix, "contentSchemaVersion"),
                "지원하는 본문 스키마 버전은 1입니다."
            )
        }
        if (document == null || !document.isObject()) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문은 JSON 객체여야 합니다.")
        }
        val bytes: Int
        try { bytes = objectMapper.writeValueAsString(document).toByteArray(StandardCharsets.UTF_8).size } catch (exception: Exception) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문 JSON을 읽을 수 없습니다.")
        }
        if (bytes > MAX_DOCUMENT_BYTES) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문 JSON은 256KiB 이하여야 합니다.")
        }

        val state = ValidationState(path(fieldPrefix, "contentDocument"))
        validateDocument(document, state)
        val contentText: String = state.text.toString().trim { Character.isWhitespace(it) }
        if (contentText.length > MAX_TEXT_LENGTH) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문의 일반 텍스트는 10,000자 이하여야 합니다.")
        }
        if (contentText.isEmpty() && state.attachmentIds.isEmpty()) {
            throw invalid(path(fieldPrefix, "contentDocument"), "본문 텍스트 또는 이미지가 필요합니다.")
        }
        return ValidatedRichText(
            title,
            document.deepCopy(),
            contentText,
            SCHEMA_VERSION,
            java.util.Set.copyOf<UUID>(state.attachmentIds)
        )
    }

    private fun validateDocument(document: JsonNode, state: ValidationState) {
        requireOnly(document, state.path, mutableSetOf<String>("type", "content"))
        requireTextValue(document, "type", "doc", state.path)
        val content = requiredArray(document, "content", state.path)
        if (content.isEmpty()) throw invalid(state.path + ".content", "본문 노드가 필요합니다.")
        for (index in 0..<content.size()) {
            validateNode(content.get(index), state, 1, BLOCK_NODES, state.path + ".content[" + index + "]")
        }
    }

    private fun validateNode(
        node: JsonNode,
        state: ValidationState,
        depth: Int,
        allowedTypes: MutableSet<String>,
        path: String?
    ) {
        if (!node.isObject()) throw invalid(path, "노드는 JSON 객체여야 합니다.")
        if (depth > MAX_DEPTH) throw invalid(path, "본문 중첩 깊이는 20 이하여야 합니다.")
        state.nodeCount++
        if (state.nodeCount > MAX_NODES) throw invalid(path, "본문 노드는 2,000개 이하여야 합니다.")
        val type = requiredText(node, "type", path)
        if (!allowedTypes.contains(type)) throw invalid(path + ".type", "허용되지 않은 노드입니다: " + type)

        when (type) {
            "text" -> validateText(node, state, path)
            "paragraph" -> validateTextBlock(node, state, depth, path, false)
            "heading" -> validateTextBlock(node, state, depth, path, true)
            "image" -> validateImage(node, state, path)
            "bulletList" -> validateList(node, state, depth, path, false)
            "orderedList" -> validateList(node, state, depth, path, true)
            "listItem" -> validateContainer(node, state, depth, path, BLOCK_NODES, true)
            "blockquote" -> validateContainer(node, state, depth, path, BLOCK_NODES, true)
            "horizontalRule" -> {
                requireOnly(node, path, mutableSetOf<String>("type"))
                appendSeparator(state.text)
            }

            "table" -> validateTable(node, state, depth, path)
            "tableRow" -> validateTableRow(node, state, depth, path)
            "tableHeader", "tableCell" -> validateContainer(node, state, depth, path, BLOCK_NODES, true)
            else -> throw invalid(path + ".type", "허용되지 않은 노드입니다: " + type)
        }
    }

    private fun validateText(node: JsonNode, state: ValidationState, path: String?) {
        requireOnly(node, path, mutableSetOf<String>("type", "text", "marks"))
        val text = requiredText(node, "text", path)
        if (text.isEmpty()) throw invalid(path + ".text", "빈 텍스트 노드는 허용하지 않습니다.")
        val marks = node.get("marks")
        if (marks != null) validateMarks(marks, path + ".marks")
        state.text.append(text)
        if (state.text.length > MAX_TEXT_LENGTH) {
            throw invalid(state.path + ".contentDocument", "본문의 일반 텍스트는 10,000자 이하여야 합니다.")
        }
    }

    private fun validateTextBlock(
        node: JsonNode,
        state: ValidationState,
        depth: Int,
        path: String?,
        heading: Boolean
    ) {
        requireOnly(node, path, mutableSetOf<String>("type", "attrs", "content"))
        val attrs = node.get("attrs")
        if (heading) {
            if (attrs == null || !attrs.isObject()) throw invalid(path + ".attrs", "heading attrs가 필요합니다.")
            requireOnly(attrs, path + ".attrs", mutableSetOf<String>("level", "textAlign"))
            val level = requiredInt(attrs, "level", path + ".attrs")
            if (level < 1 || level > 6) throw invalid(path + ".attrs.level", "heading level은 1~6이어야 합니다.")
            validateOptionalTextAlign(attrs, path + ".attrs")
        } else if (attrs != null) {
            if (!attrs.isObject()) throw invalid(path + ".attrs", "attrs는 객체여야 합니다.")
            requireOnly(attrs, path + ".attrs", mutableSetOf<String>("textAlign"))
            validateOptionalTextAlign(attrs, path + ".attrs")
        }
        val content = node.get("content")
        if (content != null) {
            if (!content.isArray()) throw invalid(path + ".content", "content는 배열이어야 합니다.")
            for (index in 0..<content.size()) {
                validateNode(content.get(index), state, depth + 1, INLINE_NODES, path + ".content[" + index + "]")
            }
        }
        appendSeparator(state.text)
    }

    private fun validateImage(node: JsonNode, state: ValidationState, path: String?) {
        requireOnly(node, path, mutableSetOf<String>("type", "attrs"))
        val attrs = node.get("attrs")
        if (attrs == null || !attrs.isObject()) throw invalid(path + ".attrs", "image attrs가 필요합니다.")
        requireOnly(attrs, path + ".attrs", mutableSetOf<String>("attachmentId", "alt", "title", "width", "height"))
        val attachmentId = requiredText(attrs, "attachmentId", path + ".attrs")
        try { state.attachmentIds.add(UUID.fromString(attachmentId)) } catch (exception: Exception) {
            throw invalid(path + ".attrs.attachmentId", "올바른 첨부 UUID가 아닙니다.")
        }
        validateOptionalShortText(attrs, "alt", 300, path + ".attrs")
        validateOptionalShortText(attrs, "title", 300, path + ".attrs")
        if ((attrs.get("width") == null) != (attrs.get("height") == null)) {
            throw invalid(path + ".attrs", "이미지 width와 height는 함께 입력해야 합니다.")
        }
        validateOptionalImageDimension(attrs, "width", MIN_IMAGE_WIDTH, MAX_IMAGE_WIDTH, path + ".attrs")
        validateOptionalImageDimension(attrs, "height", MIN_IMAGE_HEIGHT, MAX_IMAGE_HEIGHT, path + ".attrs")
    }

    private fun validateList(
        node: JsonNode,
        state: ValidationState,
        depth: Int,
        path: String?,
        ordered: Boolean
    ) {
        requireOnly(
            node,
            path,
            if (ordered) mutableSetOf<String>("type", "attrs", "content") else mutableSetOf<String>("type", "content")
        )
        if (ordered) {
            val attrs = node.get("attrs")
            if (attrs != null) {
                if (!attrs.isObject()) throw invalid(path + ".attrs", "attrs는 객체여야 합니다.")
                requireOnly(attrs, path + ".attrs", mutableSetOf<String>("start"))
                val start = attrs.get("start")
                if (start != null && (!start.isIntegralNumber() || !start.canConvertToInt() || start.intValue() < 1 || start.intValue() > 999)) {
                    throw invalid(path + ".attrs.start", "목록 시작 번호는 1~999여야 합니다.")
                }
            }
        }
        val content = requiredArray(node, "content", path)
        if (content.isEmpty()) throw invalid(path + ".content", "목록 항목이 필요합니다.")
        for (index in 0..<content.size()) {
            validateNode(
                content.get(index),
                state,
                depth + 1,
                mutableSetOf<String>("listItem"),
                path + ".content[" + index + "]"
            )
        }
        appendSeparator(state.text)
    }

    private fun validateContainer(
        node: JsonNode,
        state: ValidationState,
        depth: Int,
        path: String?,
        allowedChildren: MutableSet<String>,
        requireContent: Boolean
    ) {
        requireOnly(node, path, mutableSetOf<String>("type", "content"))
        val content = if (requireContent) requiredArray(node, "content", path) else node.get("content")
        if (content == null) return
        if (content.isEmpty() && requireContent) throw invalid(path + ".content", "하위 노드가 필요합니다.")
        for (index in 0..<content.size()) {
            validateNode(content.get(index), state, depth + 1, allowedChildren, path + ".content[" + index + "]")
        }
        appendSeparator(state.text)
    }

    private fun validateTable(node: JsonNode, state: ValidationState, depth: Int, path: String?) {
        requireOnly(node, path, mutableSetOf<String>("type", "content"))
        val rows = requiredArray(node, "content", path)
        if (rows.isEmpty() || rows.size() > MAX_TABLE_ROWS) throw invalid(path + ".content", "표는 1~50행이어야 합니다.")
        for (index in 0..<rows.size()) {
            validateNode(
                rows.get(index),
                state,
                depth + 1,
                mutableSetOf<String>("tableRow"),
                path + ".content[" + index + "]"
            )
        }
        appendSeparator(state.text)
    }

    private fun validateTableRow(node: JsonNode, state: ValidationState, depth: Int, path: String?) {
        requireOnly(node, path, mutableSetOf<String>("type", "content"))
        val cells = requiredArray(node, "content", path)
        if (cells.isEmpty() || cells.size() > MAX_TABLE_COLUMNS) {
            throw invalid(path + ".content", "표는 행마다 1~20열이어야 합니다.")
        }
        for (index in 0..<cells.size()) {
            validateNode(
                cells.get(index), state, depth + 1, mutableSetOf<String>("tableHeader", "tableCell"),
                path + ".content[" + index + "]"
            )
        }
        appendSeparator(state.text)
    }

    private fun validateMarks(marks: JsonNode, path: String?) {
        if (!marks.isArray()) throw invalid(path, "marks는 배열이어야 합니다.")
        val seen: MutableSet<String> = HashSet<String>()
        for (index in 0..<marks.size()) {
            val mark = marks.get(index)
            val markPath = path + "[" + index + "]"
            if (!mark.isObject()) throw invalid(markPath, "mark는 객체여야 합니다.")
            val type = requiredText(mark, "type", markPath)
            if (!seen.add(type)) throw invalid(markPath + ".type", "같은 mark를 중복 적용할 수 없습니다.")
            if (MARKS_WITHOUT_ATTRS.contains(type)) {
                requireOnly(mark, markPath, mutableSetOf<String>("type"))
                continue
            }
            requireOnly(mark, markPath, mutableSetOf<String>("type", "attrs"))
            val attrs = mark.get("attrs")
            if (attrs == null || !attrs.isObject()) throw invalid(markPath + ".attrs", "mark attrs가 필요합니다.")
            when (type) {
                "fontSize" -> validateAllowedAttr(attrs, "size", FONT_SIZES, markPath + ".attrs")
                "textColor" -> validateAllowedAttr(attrs, "color", COLORS, markPath + ".attrs")
                "backgroundColor" -> validateAllowedAttr(
                    attrs, "color", BACKGROUND_COLORS, markPath + ".attrs"
                )

                "link" -> validateLink(attrs, markPath + ".attrs")
                else -> throw invalid(markPath + ".type", "허용되지 않은 mark입니다: " + type)
            }
        }
    }

    private fun validateAllowedAttr(attrs: JsonNode, key: String, allowed: MutableSet<String>, path: String?) {
        requireOnly(attrs, path, java.util.Set.of<String>(key))
        val value = requiredText(attrs, key, path)
        if (!allowed.contains(value)) throw invalid(path + "." + key, "허용 목록에 없는 값입니다.")
    }

    private fun validateLink(attrs: JsonNode, path: String?) {
        requireOnly(attrs, path, mutableSetOf<String>("href"))
        val href = requiredText(attrs, "href", path)
        if (href.length > 2048) throw invalid(path + ".href", "링크는 2,048자 이하여야 합니다.")
        try {
            val uri = URI.create(href)
            val scheme = uri.getScheme()
            require(
                !(scheme == null || uri.getHost() == null || !(scheme.equals(
                    "http",
                    ignoreCase = true
                ) || scheme.equals("https", ignoreCase = true)))
            )
        } catch (exception: Exception) {
            throw invalid(path + ".href", "http 또는 https 절대 URL만 허용합니다.")
        }
    }

    private fun validateOptionalTextAlign(attrs: JsonNode, path: String?) {
        val align = attrs.get("textAlign")
        if (align == null) return
        if (!align.isTextual() || !TEXT_ALIGNMENTS.contains(align.textValue())) {
            throw invalid(path + ".textAlign", "정렬은 left, center, right, justify만 허용합니다.")
        }
    }

    private fun validateOptionalShortText(attrs: JsonNode, key: String?, max: Int, path: String?) {
        val value = attrs.get(key)
        if (value != null && (!value.isTextual() || value.textValue().length > max)) {
            throw invalid(path + "." + key, key + "는 " + max + "자 이하 문자열이어야 합니다.")
        }
    }

    private fun validateOptionalImageDimension(
        attrs: JsonNode,
        key: String?,
        minimum: Int,
        maximum: Int,
        path: String?
    ) {
        val value = attrs.get(key)
        if (value != null && (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < minimum || value.intValue() > maximum)) {
            throw invalid(path + "." + key, key + "는 " + minimum + "~" + maximum + " 정수여야 합니다.")
        }
    }

    private fun requireOnly(`object`: JsonNode, path: String?, allowed: MutableSet<String>) {
        for (field in `object`.propertyNames()) {
            if (!allowed.contains(field)) throw invalid(path + "." + field, "허용되지 않은 필드입니다.")
        }
    }

    private fun requiredArray(`object`: JsonNode, key: String?, path: String?): JsonNode {
        val value = `object`.get(key)
        if (value == null || !value.isArray()) throw invalid(path + "." + key, key + " 배열이 필요합니다.")
        return value
    }

    private fun requiredText(`object`: JsonNode, key: String?, path: String?): String {
        val value = `object`.get(key)
        if (value == null || !value.isTextual()) throw invalid(path + "." + key, key + " 문자열이 필요합니다.")
        return value.textValue()
    }

    private fun requireTextValue(`object`: JsonNode, key: String?, expected: String, path: String?) {
        if (expected != requiredText(`object`, key, path)) throw invalid(path + "." + key, expected + " 값이어야 합니다.")
    }

    private fun requiredInt(`object`: JsonNode, key: String?, path: String?): Int {
        val value = `object`.get(key)
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw invalid(path + "." + key, key + " 정수가 필요합니다.")
        }
        return value.intValue()
    }

    private fun appendSeparator(text: StringBuilder) {
        if (!text.isEmpty() && text.get(text.length - 1) != '\n') text.append('\n')
    }

    fun path(prefix: String?, field: String?): String? {
        return if (prefix == null || prefix.isJavaBlank()) field else prefix + "." + field
    }

    private fun invalid(field: String?, reason: String?): CommunityApiException {
        return CommunityApiException(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_RICH_TEXT",
            "게시글 본문 형식을 확인해 주세요.",
            java.util.List.of<CommunityFieldError>(CommunityFieldError(field, reason))
        )
    }

    @kotlin.jvm.JvmRecord
    data class ValidatedRichText(
        val title: String?,
        val contentDocument: JsonNode?,
        val contentText: String?,
        val contentSchemaVersion: Int,
        val referencedAttachmentIds: MutableSet<UUID>?
    )

    private class ValidationState(val path: String?) {
        val text = StringBuilder()
        val attachmentIds: MutableSet<UUID> = HashSet<UUID>()
        var nodeCount = 0
    }

    companion object {
        const val SCHEMA_VERSION: Int = 1
        const val MAX_DOCUMENT_BYTES: Int = 262144
        const val MAX_TEXT_LENGTH: Int = 10000
        const val MAX_NODES: Int = 2000
        const val MAX_DEPTH: Int = 20
        const val MAX_TABLE_ROWS: Int = 50
        const val MAX_TABLE_COLUMNS: Int = 20

        private val BLOCK_NODES: MutableSet<String> = mutableSetOf<String>(
            "paragraph", "heading", "bulletList", "orderedList", "blockquote",
            "horizontalRule", "table", "image"
        )
        private val INLINE_NODES: MutableSet<String> = mutableSetOf<String>("text", "image")
        private val MARKS_WITHOUT_ATTRS: MutableSet<String> =
            mutableSetOf<String>("bold", "italic", "underline", "strike")
        private val FONT_SIZES: MutableSet<String> = mutableSetOf<String>(
            "12px", "14px", "16px", "18px", "20px", "24px", "28px", "32px"
        )
        private val COLORS: MutableSet<String> = mutableSetOf<String>(
            "#000000", "#374151", "#6b7280", "#ffffff", "#dc2626", "#ea580c",
            "#ca8a04", "#16a34a", "#2563eb", "#7c3aed", "#db2777"
        )
        private val BACKGROUND_COLORS: MutableSet<String> = mutableSetOf<String>(
            "#fef2f2", "#fff7ed", "#fefce8", "#f0fdf4", "#eff6ff", "#f5f3ff",
            "#fdf2f8", "#f3f4f6", "#ffffff"
        )
        private val TEXT_ALIGNMENTS: MutableSet<String> = mutableSetOf<String>("left", "center", "right", "justify")
        private const val MIN_IMAGE_WIDTH = 80
        private const val MAX_IMAGE_WIDTH = 1600
        private const val MIN_IMAGE_HEIGHT = 60
        private const val MAX_IMAGE_HEIGHT = 1200
    }
}
