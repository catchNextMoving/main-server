package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityPostAttachment;
import wcwdfu.weasel.community.domain.CommunityPostBookmark;
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository;
import wcwdfu.weasel.community.infra.CommunityNoticeContentRepository;
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository;
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository;
import wcwdfu.weasel.community.infra.CommunityPostAttachmentCountProjection;
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository;
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.domain.UserStatus;

class CommunityResponseMapperTest {
    private final CommunityNoticeContentRepository noticeContentRepository =
        mock(CommunityNoticeContentRepository.class);
    private final CommunityPostAttachmentRepository attachmentRepository =
        mock(CommunityPostAttachmentRepository.class);
    private final CommunityPostReactionRepository postReactionRepository =
        mock(CommunityPostReactionRepository.class);
    private final CommunityCommentReactionRepository commentReactionRepository =
        mock(CommunityCommentReactionRepository.class);
    private final CommunityPostBookmarkRepository bookmarkRepository =
        mock(CommunityPostBookmarkRepository.class);
    private CommunityResponseMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new CommunityResponseMapper(
            new CommunityPostResponseAssembler(
                noticeContentRepository, attachmentRepository, postReactionRepository, bookmarkRepository
            ),
            new CommunityCommentResponseAssembler(commentReactionRepository)
        );
        when(noticeContentRepository.findAllByPostIdIn(any())).thenReturn(List.of());
        when(noticeContentRepository.findSummariesByPostIdIn(any())).thenReturn(List.of());
        when(postReactionRepository.findAllByPostIdInAndUserId(any(), any())).thenReturn(List.of());
        when(commentReactionRepository.findAllByCommentIdInAndUserId(any(), any())).thenReturn(List.of());
        when(bookmarkRepository.findAllByPostIdInAndUserId(any(), any())).thenReturn(List.of());
        when(attachmentRepository.countByPostIdIn(any())).thenReturn(List.of());
    }

    @Test
    void postMarksTheAuthenticatedAuthorAndIncludesAttachmentMetadata() {
        UserAccount author = user(1L);
        CommunityPost post = post(author);
        ReflectionTestUtils.setField(post, "id", 10L);
        CommunityPostAttachment attachment = new CommunityPostAttachment(
            UUID.randomUUID(), author, "LOCAL", "community/image.png",
            "image.png", "image/png", 4096L
        );
        attachment.attachTo(post, 0);
        when(attachmentRepository.findAllByPostIdInOrderBySortOrderAsc(any())).thenReturn(List.of(attachment));
        when(bookmarkRepository.findAllByPostIdInAndUserId(List.of(10L), 1L))
            .thenReturn(List.of(new CommunityPostBookmark(post, author)));

        CommunityPostResponse response = mapper.post(post, new CommunityActor(author));

        assertThat(response.isAuthor()).isTrue();
        assertThat(response.isBookmarked()).isTrue();
        assertThat(response.imageAttachments()).singleElement().satisfies(image -> {
            assertThat(image.contentType()).isEqualTo("image/png");
            assertThat(image.size()).isEqualTo(4096L);
            assertThat(image.sortOrder()).isZero();
        });
    }

    @Test
    void postDoesNotMarkAnotherAuthenticatedUserAsAuthor() {
        UserAccount author = user(1L);
        CommunityPost post = post(author);
        ReflectionTestUtils.setField(post, "id", 10L);
        when(attachmentRepository.findAllByPostIdInOrderBySortOrderAsc(any())).thenReturn(List.of());

        CommunityPostResponse response = mapper.post(post, new CommunityActor(user(2L)));

        assertThat(response.isAuthor()).isFalse();
    }

    @Test
    void commentMarksOnlyTheAuthenticatedAuthor() {
        UserAccount author = user(1L);
        CommunityPost post = post(author);
        ReflectionTestUtils.setField(post, "id", 10L);
        CommunityComment comment = new CommunityComment(post, null, author, (short) 0, "comment");
        ReflectionTestUtils.setField(comment, "id", 20L);

        var ownResponse = mapper.comment(comment, new CommunityActor(author));
        var otherResponse = mapper.comment(comment, new CommunityActor(user(2L)));
        var anonymousResponse = mapper.comment(comment, null);

        assertThat(ownResponse.isAuthor()).isTrue();
        assertThat(ownResponse.postCategory()).isEqualTo("free");
        assertThat(otherResponse.isAuthor()).isFalse();
        assertThat(anonymousResponse.isAuthor()).isFalse();

        comment.delete();
        post.delete();
        var deletedResponse = mapper.comment(comment, new CommunityActor(author));
        assertThat(deletedResponse.isDeleted()).isTrue();
        assertThat(deletedResponse.isPostDeleted()).isTrue();
    }

    @Test
    void listSummaryExposesAttachmentCountWithoutAttachmentDetails() {
        CommunityPostSummaryProjection post = mock(CommunityPostSummaryProjection.class);
        CommunityPostAttachmentCountProjection attachmentCount =
            mock(CommunityPostAttachmentCountProjection.class);
        CommunityPostSummaryProjection.AuthorProjection author =
            mock(CommunityPostSummaryProjection.AuthorProjection.class);
        when(post.getId()).thenReturn(10L);
        when(post.getCategory()).thenReturn(CommunityCategory.FREE);
        when(post.getAuthor()).thenReturn(author);
        when(post.getTitle()).thenReturn("title");
        when(post.getContentText()).thenReturn("preview");
        when(post.getCreatedAt()).thenReturn(Instant.now());
        when(post.getUpdatedAt()).thenReturn(Instant.now());
        when(author.getId()).thenReturn(1L);
        when(author.getNickname()).thenReturn("author");
        when(author.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(author.getRole()).thenReturn(UserRole.USER);
        when(attachmentCount.getPostId()).thenReturn(10L);
        when(attachmentCount.getAttachmentCount()).thenReturn(2L);
        when(attachmentRepository.countByPostIdIn(List.of(10L))).thenReturn(List.of(attachmentCount));

        CommunityPostSummaryResponse response = mapper.summaries(List.of(post), null).getFirst();
        List<String> fields = Arrays.stream(CommunityPostSummaryResponse.class.getRecordComponents())
            .map(component -> component.getName())
            .toList();

        assertThat(response.contentText()).isEqualTo("preview");
        assertThat(response.imageAttachmentCount()).isEqualTo(2L);
        assertThat(fields).doesNotContain("contentDocument", "contentSchemaVersion", "imageAttachments");
    }

    @Test
    void deletedSummaryKeepsStateWithoutExposingDeletedContent() {
        CommunityPostSummaryProjection post = mock(CommunityPostSummaryProjection.class);
        CommunityPostSummaryProjection.AuthorProjection author =
            mock(CommunityPostSummaryProjection.AuthorProjection.class);
        when(post.getId()).thenReturn(10L);
        when(post.getCategory()).thenReturn(CommunityCategory.FREE);
        when(post.getAuthor()).thenReturn(author);
        when(post.getTitle()).thenReturn("deleted title");
        when(post.getContentText()).thenReturn("deleted content");
        when(post.getCreatedAt()).thenReturn(Instant.now());
        when(post.getUpdatedAt()).thenReturn(Instant.now());
        when(post.getDeletedAt()).thenReturn(Instant.now());
        when(author.getId()).thenReturn(1L);
        when(author.getNickname()).thenReturn("author");
        when(author.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(author.getRole()).thenReturn(UserRole.USER);

        CommunityPostSummaryResponse response = mapper.summaries(List.of(post), null).getFirst();

        assertThat(response.isDeleted()).isTrue();
        assertThat(response.title()).isNull();
        assertThat(response.contentText()).isNull();
        assertThat(response.noticeContents()).isEmpty();
        assertThat(response.imageAttachmentCount()).isZero();
    }

    private UserAccount user(Long id) {
        UserAccount account = new UserAccount(
            "sub-" + id, id + "@example.com", true, "user-" + id, "User", null, Instant.now()
        );
        ReflectionTestUtils.setField(account, "id", id);
        return account;
    }

    private CommunityPost post(UserAccount author) {
        return new CommunityPost(
            CommunityCategory.FREE,
            author,
            "title",
            new ObjectMapper().createObjectNode().put("type", "doc"),
            "content",
            1
        );
    }
}
