package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CommunityRichTextValidatorTest {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final CommunityRichTextValidator validator = new CommunityRichTextValidator(objectMapper);

    @Test
    void validatesDocumentAndExtractsServerOwnedPlainTextAndImageIds() throws Exception {
        UUID attachmentId = UUID.randomUUID();
        JsonNode document = objectMapper.readTree("""
            {
              "type": "doc",
              "content": [
                {
                  "type": "heading",
                  "attrs": {"level": 2, "textAlign": "center"},
                  "content": [{"type": "text", "text": "제목", "marks": [{"type": "bold"}]}]
                },
                {
                  "type": "paragraph",
                  "content": [{"type": "text", "text": "본문"}]
                },
                {"type": "image", "attrs": {"attachmentId": "%s", "alt": "차트", "width": 480, "height": 240}}
              ]
            }
            """.formatted(attachmentId));

        var result = validator.validate("", " 게시글 ", document, 1);

        assertThat(result.title()).isEqualTo("게시글");
        assertThat(result.contentText()).isEqualTo("제목\n본문");
        assertThat(result.referencedAttachmentIds()).containsExactly(attachmentId);
    }

    @Test
    void rejectsImageDimensionsOutsideTheAllowedRange() throws Exception {
        UUID attachmentId = UUID.randomUUID();
        JsonNode document = objectMapper.readTree("""
            {
              "type": "doc",
              "content": [
                {"type": "image", "attrs": {"attachmentId": "%s", "width": 40, "height": 240}}
              ]
            }
            """.formatted(attachmentId));

        assertThatThrownBy(() -> validator.validate("", "제목", document, 1))
            .isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_RICH_TEXT");
    }

    @Test
    void rejectsHtmlAndArbitraryStyleFields() throws Exception {
        JsonNode document = objectMapper.readTree("""
            {
              "type": "doc",
              "content": [
                {"type": "paragraph", "attrs": {"style": "position:fixed"},
                 "content": [{"type": "text", "text": "본문"}]}
              ]
            }
            """);

        assertThatThrownBy(() -> validator.validate("", "제목", document, 1))
            .isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_RICH_TEXT");
    }

    @Test
    void rejectsJavascriptAndRelativeLinks() throws Exception {
        JsonNode document = objectMapper.readTree("""
            {
              "type": "doc",
              "content": [{
                "type": "paragraph",
                "content": [{
                  "type": "text",
                  "text": "링크",
                  "marks": [{"type": "link", "attrs": {"href": "javascript:alert(1)"}}]
                }]
              }]
            }
            """);

        assertThatThrownBy(() -> validator.validate("", "제목", document, 1))
            .isInstanceOf(CommunityApiException.class);
    }

    @Test
    void rejectsUnknownNodeAndUnsupportedSchemaVersion() throws Exception {
        JsonNode document = objectMapper.readTree("""
            {"type":"doc","content":[{"type":"iframe","attrs":{"src":"https://example.com"}}]}
            """);

        assertThatThrownBy(() -> validator.validate("", "제목", document, 1))
            .isInstanceOf(CommunityApiException.class);
        assertThatThrownBy(() -> validator.validate("", "제목", validDocument(), 2))
            .isInstanceOf(CommunityApiException.class);
    }

    @Test
    void acceptsListsTablesAlignmentColorsAndSafeLink() throws Exception {
        JsonNode document = objectMapper.readTree("""
            {
              "type": "doc",
              "content": [
                {
                  "type": "orderedList",
                  "attrs": {"start": 3},
                  "content": [{
                    "type": "listItem",
                    "content": [{
                      "type": "paragraph",
                      "attrs": {"textAlign": "right"},
                      "content": [{
                        "type": "text",
                        "text": "항목",
                        "marks": [
                          {"type": "underline"},
                          {"type": "fontSize", "attrs": {"size": "18px"}},
                          {"type": "textColor", "attrs": {"color": "#2563eb"}},
                          {"type": "backgroundColor", "attrs": {"color": "#eff6ff"}},
                          {"type": "link", "attrs": {"href": "https://example.com/path"}}
                        ]
                      }]
                    }]
                  }]
                },
                {
                  "type": "table",
                  "content": [{
                    "type": "tableRow",
                    "content": [
                      {"type": "tableHeader", "content": [{"type": "paragraph", "content": [{"type": "text", "text": "열"}]}]},
                      {"type": "tableCell", "content": [{"type": "paragraph", "content": [{"type": "text", "text": "값"}]}]}
                    ]
                  }]
                }
              ]
            }
            """);

        var result = validator.validate("", "제목", document, 1);

        assertThat(result.contentText()).isEqualTo("항목\n열\n값");
    }

    @Test
    void rejectsColorOutsideAllowlistAndOversizedJson() throws Exception {
        JsonNode invalidColor = objectMapper.readTree("""
            {
              "type":"doc",
              "content":[{"type":"paragraph","content":[{
                "type":"text","text":"본문",
                "marks":[{"type":"textColor","attrs":{"color":"#123456"}}]
              }]}]
            }
            """);
        String oversizedText = "가".repeat(CommunityRichTextValidator.MAX_DOCUMENT_BYTES);
        JsonNode oversized = objectMapper.createObjectNode()
            .put("type", "doc")
            .set("content", objectMapper.createArrayNode().add(
                objectMapper.createObjectNode().put("type", "paragraph").set(
                    "content",
                    objectMapper.createArrayNode().add(
                        objectMapper.createObjectNode().put("type", "text").put("text", oversizedText)
                    )
                )
            ));

        assertThatThrownBy(() -> validator.validate("", "제목", invalidColor, 1))
            .isInstanceOf(CommunityApiException.class);
        assertThatThrownBy(() -> validator.validate("", "제목", oversized, 1))
            .isInstanceOf(CommunityApiException.class)
            .hasMessage("게시글 본문 형식을 확인해 주세요.");
    }

    private JsonNode validDocument() throws Exception {
        return objectMapper.readTree("""
            {"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"본문"}]}]}
            """);
    }
}
