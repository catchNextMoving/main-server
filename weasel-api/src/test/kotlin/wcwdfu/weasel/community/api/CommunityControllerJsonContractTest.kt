package wcwdfu.weasel.community.api

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.http.MediaType
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest
import wcwdfu.weasel.community.api.response.CommunityAuthorResponse
import wcwdfu.weasel.community.api.response.CommunityImageAttachmentResponse
import wcwdfu.weasel.community.api.response.CommunityNoticeContentResponse
import wcwdfu.weasel.community.api.response.CommunityPostResponse
import wcwdfu.weasel.community.service.CommunityActorResolver
import wcwdfu.weasel.community.service.CommunityAttachmentService
import wcwdfu.weasel.community.service.CommunityService
import java.time.Instant

@Tag("medium")
class CommunityControllerJsonContractTest {
    private val objectMapper: JsonMapper = JsonMapper.builder().findAndAddModules().build()
    private val communityService: CommunityService = Mockito.mock<CommunityService>(CommunityService::class.java)
    private val mockMvc = MockMvcBuilders.standaloneSetup(
        CommunityController(
            communityService,
            Mockito.mock<CommunityAttachmentService>(CommunityAttachmentService::class.java),
            Mockito.mock<CommunityActorResolver>(CommunityActorResolver::class.java)
        )
    )
        .setControllerAdvice(CommunityApiExceptionHandler())
        .setCustomArgumentResolvers(AuthenticationPrincipalArgumentResolver())
        .setMessageConverters(JacksonJsonHttpMessageConverter(objectMapper))
        .build()

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = [true, false])
    fun pinsPostUsingOriginalIsPinnedJsonField(pinned: Boolean) {
        mockMvc.perform(
            MockMvcRequestBuilders.patch("/api/v1/community/posts/101/pin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"isPinned":$pinned}""")
        ).andExpect(MockMvcResultMatchers.status().isOk())
        Mockito.verify(communityService).pinPost(null, 101L, pinned)
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = [true, false])
    fun invalidPostContainersAreRejectedBeforeCallingService(create: Boolean) {
        val invalidFields = listOf(
            """"noticeContents":{" ":{"title":"notice"}},"attachmentIds":[]""",
            """"noticeContents":{"ko":null},"attachmentIds":[]""",
            """"attachmentIds":[null]""",
            """"noticeContents":{"ko":{"title":"${"a".repeat(161)}"}},"attachmentIds":[]"""
        )
        for (fields in invalidFields) {
            val request = if (create) MockMvcRequestBuilders.post("/api/v1/community/posts")
                else MockMvcRequestBuilders.patch("/api/v1/community/posts/101")
            val category = if (create) """"category":"notices",""" else ""
            mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content("{$category$fields}"))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("COMMUNITY_INVALID_REQUEST"))
        }
        Mockito.verifyNoInteractions(communityService)
    }
    @Test
    @kotlin.Throws(Exception::class)
    fun createsPostFromRichTextJsonAndReturnsTheOriginalDocumentShape() {
        org.mockito.kotlin.whenever(
            communityService.createPost(
                ArgumentMatchers.isNull<OAuth2User?>(),
                org.mockito.kotlin.anyOrNull<CreateCommunityPostRequest>()
            )
        ).thenReturn(
            CommunityPostResponse(
                "101",
                "free",
                CommunityAuthorResponse("1", "작성자", "member"),
                "제목",
                objectMapper.readTree(
                    """{"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"본문"}]}]}"""
                ),
                "본문",
                1,
                java.util.Map.of<String, CommunityNoticeContentResponse>(),
                Instant.parse("2026-08-14T00:00:00Z"),
                Instant.parse("2026-08-14T00:00:00Z"),
                0,
                0,
                0,
                0,
                null,
                false,
                true,
                false,
                mutableListOf<CommunityImageAttachmentResponse>()
            )
        )

        mockMvc.perform(
            MockMvcRequestBuilders.post("/api/v1/community/posts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{
  "category":"free",
  "title":"제목",
  "contentDocument":{
    "type":"doc",
    "content":[{"type":"paragraph","content":[{"type":"text","text":"본문"}]}]
  },
  "contentSchemaVersion":1,
  "attachmentIds":[]
}"""
                )
        )
            .andExpect(MockMvcResultMatchers.status().isCreated())
            .andExpect(MockMvcResultMatchers.jsonPath("$.isPinned").value(false))
            .andExpect(MockMvcResultMatchers.jsonPath("$.pinned").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.contentDocument.type").value("doc"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.contentDocument.content[0].type").value("paragraph"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.contentDocument.object").doesNotExist())

        val requestCaptor =
            org.mockito.kotlin.argumentCaptor<CreateCommunityPostRequest>()
        Mockito.verify<CommunityService>(communityService)
            .createPost(ArgumentMatchers.isNull<OAuth2User?>(), requestCaptor.capture())
        Assertions.assertThat(requestCaptor.lastValue.contentDocument!!.path("type").asText()).isEqualTo("doc")
        Assertions.assertThat(requestCaptor.lastValue.contentDocument!!.path("content").isArray()).isTrue()
    }
}
