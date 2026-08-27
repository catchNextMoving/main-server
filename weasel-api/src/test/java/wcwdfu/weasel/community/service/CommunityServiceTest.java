package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import wcwdfu.weasel.community.api.request.CreateCommunityCommentRequest;
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest;
import wcwdfu.weasel.community.api.request.CommunityNoticeContentRequest;
import wcwdfu.weasel.community.api.response.CommunityCommentResponse;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityPostReaction;
import wcwdfu.weasel.community.domain.CommunityReactionType;
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository;
import wcwdfu.weasel.community.infra.CommunityCommentRepository;
import wcwdfu.weasel.community.infra.CommunityNoticeContentRepository;
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;

class CommunityServiceTest {
    private final CommunityPostRepository postRepository = mock(CommunityPostRepository.class);
    private final CommunityNoticeContentRepository noticeContentRepository = mock(CommunityNoticeContentRepository.class);
    private final CommunityCommentRepository commentRepository = mock(CommunityCommentRepository.class);
    private final CommunityPostReactionRepository postReactionRepository = mock(CommunityPostReactionRepository.class);
    private final CommunityCommentReactionRepository commentReactionRepository = mock(CommunityCommentReactionRepository.class);
    private final CommunityActorResolver actorResolver = mock(CommunityActorResolver.class);
    private final CommunityResponseMapper responseMapper = mock(CommunityResponseMapper.class);
    private final CommunityPostViewService viewService = mock(CommunityPostViewService.class);
    private final CommunityAttachmentService attachmentService = mock(CommunityAttachmentService.class);
    private final CommunityAuditService auditService = mock(CommunityAuditService.class);
    private final CommunityBookmarkService bookmarkService = mock(CommunityBookmarkService.class);
    private final CommunityMyActivityService myActivityService = mock(CommunityMyActivityService.class);
    private CommunityService service;
    private CommunityActor actor;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        actor = new CommunityActor(user(1L));
        when(actorResolver.require(any())).thenReturn(actor);
        CommunityAuthorizationPolicy authorizationPolicy = new CommunityAuthorizationPolicy();
        CommunityContentValidator contentValidator = new CommunityContentValidator();
        CommunityPostContentService postContentService = new CommunityPostContentService(
            new CommunityRichTextValidator(objectMapper),
            noticeContentRepository
        );
        CommunityPostService postService = new CommunityPostService(
            postRepository,
            actorResolver,
            authorizationPolicy,
            contentValidator,
            postContentService,
            responseMapper,
            viewService,
            attachmentService,
            auditService
        );
        CommunityCommentService commentService = new CommunityCommentService(
            postRepository,
            commentRepository,
            actorResolver,
            authorizationPolicy,
            contentValidator,
            responseMapper,
            auditService
        );
        CommunityReactionService reactionService = new CommunityReactionService(
            postRepository,
            commentRepository,
            postReactionRepository,
            commentReactionRepository,
            actorResolver,
            contentValidator,
            responseMapper
        );
        service = new CommunityService(
            postService,
            commentService,
            reactionService,
            bookmarkService,
            myActivityService
        );
    }

    @Test
    void replyToReplyIsFlattenedUnderRootComment() {
        CommunityPost post = post(10L);
        CommunityComment root = comment(100L, post, null, (short) 0);
        CommunityComment reply = comment(101L, post, root, (short) 1);
        CommunityCommentResponse expected = mock(CommunityCommentResponse.class);
        when(postRepository.findActiveByIdForUpdate(10L)).thenReturn(Optional.of(post));
        when(commentRepository.findByIdForUpdate(101L)).thenReturn(Optional.of(reply));
        when(commentRepository.save(any())).thenAnswer(invocation -> {
            CommunityComment saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 102L);
            return saved;
        });
        when(responseMapper.comment(any(), any())).thenReturn(expected);

        CommunityCommentResponse actual = service.createComment(
            null, 10L, new CreateCommunityCommentRequest(" reply ", 101L)
        );

        ArgumentCaptor<CommunityComment> captor = ArgumentCaptor.forClass(CommunityComment.class);
        verify(commentRepository).save(captor.capture());
        assertThat(captor.getValue().getDepth()).isEqualTo((short) 1);
        assertThat(captor.getValue().getParentComment()).isSameAs(root);
        assertThat(captor.getValue().getContent()).isEqualTo("reply");
        assertThat(post.getCommentCount()).isEqualTo(1);
        assertThat(actual).isSameAs(expected);
    }

    @Test
    void parentFromAnotherPostIsRejected() {
        CommunityPost post = post(10L);
        CommunityComment otherParent = comment(100L, post(11L), null, (short) 0);
        when(postRepository.findActiveByIdForUpdate(10L)).thenReturn(Optional.of(post));
        when(commentRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(otherParent));

        assertThatThrownBy(() -> service.createComment(
            null, 10L, new CreateCommunityCommentRequest("reply", 100L)
        )).isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_COMMENT_PARENT_MISMATCH");
    }

    @Test
    void pressingSamePostReactionAgainCancelsIt() {
        CommunityPost post = post(10L);
        post.changeReactionCounts(null, CommunityReactionType.LIKE);
        CommunityPostReaction reaction = new CommunityPostReaction(post, actor.user(), CommunityReactionType.LIKE);
        CommunityPostResponse expected = mock(CommunityPostResponse.class);
        when(postRepository.findActiveByIdForUpdate(10L)).thenReturn(Optional.of(post));
        when(postReactionRepository.findForUpdateByPostIdAndUserId(10L, 1L)).thenReturn(Optional.of(reaction));
        when(responseMapper.post(post, actor)).thenReturn(expected);

        CommunityPostResponse actual = service.reactToPost(null, 10L, "like");

        verify(postReactionRepository).delete(reaction);
        assertThat(post.getLikeCount()).isZero();
        assertThat(actual).isSameAs(expected);
    }

    @Test
    void noticesRejectPostReaction() {
        CommunityPost notice = CommunityPost.notice(user(2L));
        ReflectionTestUtils.setField(notice, "id", 10L);
        when(postRepository.findActiveByIdForUpdate(10L)).thenReturn(Optional.of(notice));

        assertThatThrownBy(() -> service.reactToPost(null, 10L, "like"))
            .isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_POST_REACTION_NOT_ALLOWED");
    }

    @Test
    void noticePageSizeIsCappedAtTen() {
        when(postRepository.findByCategoryAndDeletedAtIsNull(any(), any(), any()))
            .thenReturn(new PageImpl<>(List.of()));
        when(responseMapper.summaries(any(), any())).thenReturn(List.of());

        service.posts(null, "notices", 1, 100);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(postRepository).findByCategoryAndDeletedAtIsNull(any(), captor.capture(), any());
        assertThat(captor.getValue().getPageSize()).isEqualTo(10);
        assertThat(captor.getValue().getSort().getOrderFor("pinned").getDirection().isDescending()).isTrue();
        assertThat(captor.getValue().getSort().getOrderFor("createdAt").getDirection().isDescending()).isTrue();
        assertThat(captor.getValue().getSort().getOrderFor("id").getDirection().isDescending()).isTrue();
    }

    @Test
    void authorCanLoadPostForEditWithoutRecordingAnotherView() {
        CommunityPost ownPost = post(actor.user());
        ReflectionTestUtils.setField(ownPost, "id", 10L);
        CommunityPostResponse expected = mock(CommunityPostResponse.class);
        when(postRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(ownPost));
        when(responseMapper.post(ownPost, actor)).thenReturn(expected);

        CommunityPostResponse actual = service.postForEdit(null, 10L);

        assertThat(actual).isSameAs(expected);
        verify(viewService, never()).recordView(any());
    }

    @Test
    void anotherUserCannotLoadPostForEdit() {
        CommunityPost anotherUsersPost = post(10L);
        when(postRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(anotherUsersPost));

        assertThatThrownBy(() -> service.postForEdit(null, 10L))
            .isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_FORBIDDEN");
    }

    @Test
    void adminCanLoadAnotherUsersPostForEdit() {
        ReflectionTestUtils.setField(actor.user(), "role", UserRole.ADMIN);
        CommunityPost anotherUsersPost = post(10L);
        CommunityPostResponse expected = mock(CommunityPostResponse.class);
        when(postRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(anotherUsersPost));
        when(responseMapper.post(anotherUsersPost, actor)).thenReturn(expected);

        assertThat(service.postForEdit(null, 10L)).isSameAs(expected);
        verify(viewService, never()).recordView(any());
    }

    @Test
    void createsGeneralPostFromRichTextAndStoresServerExtractedText() throws Exception {
        CommunityPostResponse expected = mock(CommunityPostResponse.class);
        when(postRepository.save(any())).thenAnswer(invocation -> {
            CommunityPost saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 10L);
            return saved;
        });
        when(responseMapper.post(any(), any())).thenReturn(expected);

        CommunityPostResponse actual = service.createPost(null, new CreateCommunityPostRequest(
            "free",
            " 제목 ",
            objectMapper.readTree("""
                {"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"본문"}]}]}
                """),
            1,
            null,
            List.of()
        ));

        ArgumentCaptor<CommunityPost> captor = ArgumentCaptor.forClass(CommunityPost.class);
        verify(postRepository).save(captor.capture());
        assertThat(captor.getValue().getTitle()).isEqualTo("제목");
        assertThat(captor.getValue().getContentText()).isEqualTo("본문");
        assertThat(captor.getValue().getContentSchemaVersion()).isEqualTo(1);
        assertThat(actual).isSameAs(expected);
    }

    @Test
    void rejectsInlineImageMissingFromAttachmentIds() throws Exception {
        String attachmentId = java.util.UUID.randomUUID().toString();

        assertThatThrownBy(() -> service.createPost(null, new CreateCommunityPostRequest(
            "free",
            "제목",
            objectMapper.readTree("""
                {"type":"doc","content":[{"type":"image","attrs":{"attachmentId":"%s"}}]}
                """.formatted(attachmentId)),
            1,
            null,
            List.of()
        ))).isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_REQUEST");
    }

    @Test
    void createsNoticeWithSeparateKoreanAndEnglishRichTextContents() throws Exception {
        ReflectionTestUtils.setField(actor.user(), "role", UserRole.ADMIN);
        when(postRepository.save(any())).thenAnswer(invocation -> {
            CommunityPost saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 10L);
            return saved;
        });
        when(responseMapper.post(any(), any())).thenReturn(mock(CommunityPostResponse.class));
        var ko = new CommunityNoticeContentRequest("공지", document("내용"), 1);
        var en = new CommunityNoticeContentRequest("Notice", document("Content"), 1);

        service.createPost(null, new CreateCommunityPostRequest(
            "notices", null, null, null, Map.of("ko", ko, "en", en), List.of()
        ));

        verify(noticeContentRepository).saveAll(org.mockito.ArgumentMatchers.argThat(values -> {
            List<?> contents = (List<?>) values;
            return contents.size() == 2;
        }));
    }

    @Test
    void rejectsNoticeContentsForGeneralPost() throws Exception {
        var localized = new CommunityNoticeContentRequest("공지", document("내용"), 1);

        assertThatThrownBy(() -> service.createPost(null, new CreateCommunityPostRequest(
            "free", "제목", document("본문"), 1, Map.of("ko", localized), List.of()
        ))).isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_REQUEST");
    }

    private CommunityPost post(Long id) {
        CommunityPost post = post(user(2L));
        ReflectionTestUtils.setField(post, "id", id);
        return post;
    }

    private CommunityComment comment(
        Long id,
        CommunityPost post,
        CommunityComment parent,
        short depth
    ) {
        CommunityComment comment = new CommunityComment(post, parent, user(2L), depth, "content");
        ReflectionTestUtils.setField(comment, "id", id);
        return comment;
    }

    private UserAccount user(Long id) {
        UserAccount user = new UserAccount(
            "sub-" + id, id + "@example.com", true, "user-" + id, "User", null, Instant.now()
        );
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private CommunityPost post(UserAccount author) {
        return new CommunityPost(
            CommunityCategory.FREE,
            author,
            "title",
            objectMapper.createObjectNode().put("type", "doc"),
            "content",
            1
        );
    }

    private tools.jackson.databind.JsonNode document(String text) {
        return objectMapper.createObjectNode()
            .put("type", "doc")
            .set("content", objectMapper.createArrayNode().add(
                objectMapper.createObjectNode()
                    .put("type", "paragraph")
                    .set("content", objectMapper.createArrayNode().add(
                        objectMapper.createObjectNode().put("type", "text").put("text", text)
                    ))
            ));
    }
}
