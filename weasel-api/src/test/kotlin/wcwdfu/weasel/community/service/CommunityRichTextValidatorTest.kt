package wcwdfu.weasel.community.service

import java.util.UUID

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.*

class CommunityRichTextValidatorTest {
    private val objectMapper = ObjectMapper()
    private val validator = CommunityRichTextValidator(objectMapper)

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = ["\u00a0", "\u2007", "\u202f"])
    fun preservesNonBreakingSpacesWhenExtractingPlainText(space: String) {
        for (text in listOf("${space}본문${space}", space)) {
            val document = objectMapper.readTree(
                """{"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"$text"}]}]}"""
            )
            Assertions.assertThat(validator.validate("", "제목", document, 1).contentText).isEqualTo(text)
        }
    }


    @Test
    fun missingDocumentAndSchemaKeepTheValidationErrorContract() {
        Assertions.assertThatThrownBy { validator.validate("", "title", null, 1) }
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code").isEqualTo("COMMUNITY_INVALID_RICH_TEXT")
        Assertions.assertThatThrownBy { validator.validate("", "title", objectMapper.createObjectNode(), null) }
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code").isEqualTo("COMMUNITY_INVALID_RICH_TEXT")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun validatesDocumentAndExtractsServerOwnedPlainTextAndImageIds() {
        val attachmentId = UUID.randomUUID()
        val document: JsonNode? = objectMapper.readTree(
            """{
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
}""".format(attachmentId)
        )

        val result = validator.validate("", " 게시글 ", document!!, 1)

        Assertions.assertThat(result.title).isEqualTo("게시글")
        Assertions.assertThat(result.contentText).isEqualTo("제목\n본문")
        Assertions.assertThat<UUID?>(result.referencedAttachmentIds).containsExactly(attachmentId)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun rejectsImageDimensionsOutsideTheAllowedRange() {
        val attachmentId = UUID.randomUUID()
        val document: JsonNode? = objectMapper.readTree(
            """{
  "type": "doc",
  "content": [
    {"type": "image", "attrs": {"attachmentId": "%s", "width": 40, "height": 240}}
  ]
}""".format(attachmentId)
        )

        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate("", "제목", document!!, 1) })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_RICH_TEXT")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun rejectsHtmlAndArbitraryStyleFields() {
        val document: JsonNode? = objectMapper.readTree(
            """{
  "type": "doc",
  "content": [
    {"type": "paragraph", "attrs": {"style": "position:fixed"},
     "content": [{"type": "text", "text": "본문"}]}
  ]
}"""
        )

        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate("", "제목", document!!, 1) })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_RICH_TEXT")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun rejectsJavascriptAndRelativeLinks() {
        val document: JsonNode? = objectMapper.readTree(
            """{
  "type": "doc",
  "content": [{
    "type": "paragraph",
    "content": [{
      "type": "text",
      "text": "링크",
      "marks": [{"type": "link", "attrs": {"href": "javascript:alert(1)"}}]
    }]
  }]
}"""
        )

        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate("", "제목", document!!, 1) })
            .isInstanceOf(CommunityApiException::class.java)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun rejectsUnknownNodeAndUnsupportedSchemaVersion() {
        val document: JsonNode? = objectMapper.readTree(
            """{"type":"doc","content":[{"type":"iframe","attrs":{"src":"https://example.com"}}]}"""
        )

        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate("", "제목", document!!, 1) })
            .isInstanceOf(CommunityApiException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate("", "제목", validDocument()!!, 2) })
            .isInstanceOf(CommunityApiException::class.java)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun acceptsListsTablesAlignmentColorsAndSafeLink() {
        val document: JsonNode? = objectMapper.readTree(
            """{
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
}"""
        )

        val result = validator.validate("", "제목", document!!, 1)

        Assertions.assertThat(result.contentText).isEqualTo("항목\n열\n값")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun rejectsColorOutsideAllowlistAndOversizedJson() {
        val invalidColor: JsonNode? = objectMapper.readTree(
            """{
  "type":"doc",
  "content":[{"type":"paragraph","content":[{
    "type":"text","text":"본문",
    "marks":[{"type":"textColor","attrs":{"color":"#123456"}}]
  }]}]
}"""
        )
        val oversizedText: String = "가".repeat(CommunityRichTextValidator.MAX_DOCUMENT_BYTES)
        val oversized: JsonNode? = objectMapper.createObjectNode()
            .put("type", "doc")
            .set(
                "content", objectMapper.createArrayNode().add(
                    objectMapper.createObjectNode().put("type", "paragraph").set(
                        "content",
                        objectMapper.createArrayNode().add(
                            objectMapper.createObjectNode().put("type", "text").put("text", oversizedText)
                        )
                    )
                )
            )

        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate("", "제목", invalidColor!!, 1) })
            .isInstanceOf(CommunityApiException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable { validator.validate("", "제목", oversized!!, 1) })
            .isInstanceOf(CommunityApiException::class.java)
            .hasMessage("게시글 본문 형식을 확인해 주세요.")
    }

    @kotlin.Throws(Exception::class)
    private fun validDocument(): JsonNode? {
        return objectMapper.readTree(
            """{"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"본문"}]}]}"""
        )
    }
}
