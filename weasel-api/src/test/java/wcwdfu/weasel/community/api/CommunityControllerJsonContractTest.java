package wcwdfu.weasel.community.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest;
import wcwdfu.weasel.community.api.response.CommunityAuthorResponse;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.service.CommunityActorResolver;
import wcwdfu.weasel.community.service.CommunityAttachmentService;
import wcwdfu.weasel.community.service.CommunityService;

@Tag("medium")
class CommunityControllerJsonContractTest {
    private final JsonMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private final CommunityService communityService = mock(CommunityService.class);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new CommunityController(
            communityService,
            mock(CommunityAttachmentService.class),
            mock(CommunityActorResolver.class)
        ))
        .setControllerAdvice(new CommunityApiExceptionHandler())
        .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
        .setMessageConverters(new JacksonJsonHttpMessageConverter(objectMapper))
        .build();

    @Test
    void createsPostFromRichTextJsonAndReturnsTheOriginalDocumentShape() throws Exception {
        when(communityService.createPost(isNull(), any())).thenReturn(new CommunityPostResponse(
            "101",
            "free",
            new CommunityAuthorResponse("1", "작성자", "member"),
            "제목",
            objectMapper.readTree("""
                {"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"본문"}]}]}
                """),
            "본문",
            1,
            Map.of(),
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
            List.of()
        ));

        mockMvc.perform(post("/api/v1/community/posts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "category":"free",
                      "title":"제목",
                      "contentDocument":{
                        "type":"doc",
                        "content":[{"type":"paragraph","content":[{"type":"text","text":"본문"}]}]
                      },
                      "contentSchemaVersion":1,
                      "attachmentIds":[]
                    }
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.contentDocument.type").value("doc"))
            .andExpect(jsonPath("$.contentDocument.content[0].type").value("paragraph"))
            .andExpect(jsonPath("$.contentDocument.object").doesNotExist());

        ArgumentCaptor<CreateCommunityPostRequest> requestCaptor =
            ArgumentCaptor.forClass(CreateCommunityPostRequest.class);
        verify(communityService).createPost(isNull(), requestCaptor.capture());
        assertThat(requestCaptor.getValue().contentDocument().path("type").asText()).isEqualTo("doc");
        assertThat(requestCaptor.getValue().contentDocument().path("content").isArray()).isTrue();
    }
}
