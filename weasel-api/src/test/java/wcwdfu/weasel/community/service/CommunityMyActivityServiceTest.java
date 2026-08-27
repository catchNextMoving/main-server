package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse;
import wcwdfu.weasel.community.domain.CommunityReactionType;
import wcwdfu.weasel.community.infra.CommunityCommentRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection;
import wcwdfu.weasel.user.account.domain.UserAccount;

class CommunityMyActivityServiceTest {

    private final CommunityPostRepository postRepository = mock(CommunityPostRepository.class);
    private final CommunityCommentRepository commentRepository = mock(CommunityCommentRepository.class);
    private final CommunityActorResolver actorResolver = mock(CommunityActorResolver.class);
    private final CommunityResponseMapper responseMapper = mock(CommunityResponseMapper.class);
    private final CommunityMyActivityService service = new CommunityMyActivityService(
        postRepository, commentRepository, actorResolver, responseMapper
    );
    private CommunityActor actor;

    @BeforeEach
    void setUp() {
        actor = new CommunityActor(user(1L));
        when(actorResolver.require(null)).thenReturn(actor);
    }

    @Test
    void myPostsUseOneBasedPageAndCapPageSizeAtFifty() {
        CommunityPostSummaryProjection projection = mock(CommunityPostSummaryProjection.class);
        CommunityPostSummaryResponse summary = mock(CommunityPostSummaryResponse.class);
        when(postRepository.findAuthoredSummaries(any(), any())).thenAnswer(invocation -> {
            Pageable pageable = invocation.getArgument(1);
            return new PageImpl<>(List.of(projection), pageable, 1);
        });
        when(responseMapper.summaries(List.of(projection), actor)).thenReturn(List.of(summary));

        var response = service.authoredPosts(null, 2, 100);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(postRepository).findAuthoredSummaries(org.mockito.ArgumentMatchers.eq(1L), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(1);
        assertThat(pageable.getValue().getPageSize()).isEqualTo(50);
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.pageSize()).isEqualTo(50);
    }

    @Test
    void likedCommentsQueryOnlyLikeReactions() {
        PageRequest pageable = PageRequest.of(0, 20);
        when(commentRepository.findReactedComments(1L, CommunityReactionType.LIKE, pageable))
            .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        var response = service.likedComments(null, 1, 20);

        verify(commentRepository).findReactedComments(1L, CommunityReactionType.LIKE, pageable);
        assertThat(response.items()).isEmpty();
    }

    @Test
    void myActivityUsesTenItemsAsDefaultPageSize() {
        PageRequest pageable = PageRequest.of(0, 10);
        when(postRepository.findBookmarkedSummaries(1L, pageable))
            .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        var response = service.bookmarkedPosts(null, null, null);

        verify(postRepository).findBookmarkedSummaries(1L, pageable);
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.pageSize()).isEqualTo(10);
    }

    private UserAccount user(Long id) {
        UserAccount user = new UserAccount(
            "sub-" + id, id + "@example.com", true, "user-" + id, "User", null, Instant.now()
        );
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }
}
