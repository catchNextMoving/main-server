package wcwdfu.weasel.community.api

import jakarta.validation.Validation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.community.api.request.CommunityPinRequest
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest
import wcwdfu.weasel.community.api.request.UpdateCommunityPostRequest

class CommunityRequestContractTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()

    @Test
    fun pinRequestPreservesIsPinnedJsonName() {
        for (pinned in listOf(true, false)) {
            val request = mapper.readValue("""{"isPinned":$pinned}""", CommunityPinRequest::class.java)
            assertThat(request.isPinned).isEqualTo(pinned)
            val json = mapper.readTree(mapper.writeValueAsString(request))
            assertThat(json.path("isPinned").asBoolean()).isEqualTo(pinned)
            assertThat(json.has("pinned")).isFalse()
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun rejectsBlankNoticeLanguage(create: Boolean) {
        assertInvalid(
            create, """"noticeContents":{" ":{"title":"notice"}},"attachmentIds":[]""", "noticeContents", "NotBlank"
        )
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun rejectsNullNoticeContent(create: Boolean) {
        assertInvalid(
            create, """"noticeContents":{"ko":null},"attachmentIds":[]""", "noticeContents", "NotNull"
        )
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun rejectsNullAttachmentId(create: Boolean) {
        assertInvalid(
            create, """"attachmentIds":[null]""", "attachmentIds", "NotNull"
        )
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun validatesNestedNoticeTitle(create: Boolean) {
        assertInvalid(
            create, """"noticeContents":{"ko":{"title":"${"a".repeat(161)}"}},"attachmentIds":[]""", "noticeContents", "Size"
        )
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun acceptsValidNoticeAndOptionalNoticeMap(create: Boolean) {
        Validation.buildDefaultValidatorFactory().use { factory ->
            for (fields in listOf(""""attachmentIds":[]""", """"noticeContents":{"ko":{"title":"${"a".repeat(160)}"}},"attachmentIds":["00000000-0000-0000-0000-000000000001"]"""))
                assertThat(factory.validator.validate(request(create, fields))).isEmpty()
        }
    }

    private fun assertInvalid(create: Boolean, fields: String, property: String, constraint: String) {
        Validation.buildDefaultValidatorFactory().use { factory ->
            val violations = factory.validator.validate(request(create, fields))
            assertThat(violations).anySatisfy {
                assertThat(it.propertyPath.toString()).startsWith(property)
                assertThat(it.constraintDescriptor.annotation.annotationClass.simpleName).isEqualTo(constraint)
            }
        }
    }

    private fun request(create: Boolean, fields: String): Any {
        val type = if (create) CreateCommunityPostRequest::class.java else UpdateCommunityPostRequest::class.java
        val category = if (create) """"category":"notices",""" else ""
        // Record binding allows null elements here so Bean Validation itself must reject them.
        return JsonMapper.builder().build().readValue("{$category$fields}", type)
    }
}
