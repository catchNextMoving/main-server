package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityCommentReaction;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityPostBookmark;
import wcwdfu.weasel.community.domain.CommunityPostReaction;
import wcwdfu.weasel.community.domain.CommunityReactionType;
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository;
import wcwdfu.weasel.community.infra.CommunityCommentRepository;
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository;
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

@Tag("medium")
@SpringBootTest
@Transactional
class CommunityMyActivityRepositoryIntegrationTest {

    @Autowired private UserAccountRepository userRepository;
    @Autowired private CommunityPostRepository postRepository;
    @Autowired private CommunityCommentRepository commentRepository;
    @Autowired private CommunityPostReactionRepository postReactionRepository;
    @Autowired private CommunityCommentReactionRepository commentReactionRepository;
    @Autowired private CommunityPostBookmarkRepository bookmarkRepository;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void myActivityQueriesKeepDeletedPostsAndCommentsWithDeletionState() throws Exception {
        String suffix = UUID.randomUUID().toString();
        UserAccount user = userRepository.saveAndFlush(new UserAccount(
            "my-activity-" + suffix,
            "my-activity-" + suffix + "@example.com",
            true,
            "activity-" + suffix.substring(0, 6),
            "Activity User",
            null,
            Instant.now()
        ));
        CommunityPost post = postRepository.saveAndFlush(new CommunityPost(
            CommunityCategory.FREE,
            user,
            "deleted post",
            objectMapper.readTree("{\"type\":\"doc\",\"content\":[]}"),
            "deleted post content",
            1
        ));
        CommunityComment comment = commentRepository.saveAndFlush(new CommunityComment(
            post, null, user, (short) 0, "deleted comment"
        ));
        postReactionRepository.saveAndFlush(new CommunityPostReaction(post, user, CommunityReactionType.LIKE));
        commentReactionRepository.saveAndFlush(new CommunityCommentReaction(
            comment, user, CommunityReactionType.LIKE
        ));
        bookmarkRepository.saveAndFlush(new CommunityPostBookmark(post, user));
        comment.delete();
        post.delete();
        commentRepository.flush();
        postRepository.flush();
        PageRequest page = PageRequest.of(0, 20);

        var authoredPost = postRepository.findAuthoredSummaries(user.getId(), page).getContent().getFirst();
        var likedPost = postRepository.findReactedSummaries(
            user.getId(), CommunityReactionType.LIKE, page
        ).getContent().getFirst();
        var bookmarkedPost = postRepository.findBookmarkedSummaries(user.getId(), page).getContent().getFirst();
        var authoredComment = commentRepository.findAuthoredComments(user.getId(), page).getContent().getFirst();
        var likedComment = commentRepository.findReactedComments(
            user.getId(), CommunityReactionType.LIKE, page
        ).getContent().getFirst();

        assertThat(authoredPost.getDeletedAt()).isNotNull();
        assertThat(likedPost.getId()).isEqualTo(post.getId());
        assertThat(bookmarkedPost.getId()).isEqualTo(post.getId());
        assertThat(authoredComment.isDeleted()).isTrue();
        assertThat(authoredComment.getPost().isDeleted()).isTrue();
        assertThat(likedComment.getId()).isEqualTo(comment.getId());
    }
}
