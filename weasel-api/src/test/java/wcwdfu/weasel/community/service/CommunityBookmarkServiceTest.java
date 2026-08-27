package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityPostBookmark;
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;

class CommunityBookmarkServiceTest {

    private final CommunityPostRepository postRepository = mock(CommunityPostRepository.class);
    private final CommunityPostBookmarkRepository bookmarkRepository = mock(CommunityPostBookmarkRepository.class);
    private final CommunityActorResolver actorResolver = mock(CommunityActorResolver.class);
    private final CommunityResponseMapper responseMapper = mock(CommunityResponseMapper.class);
    private final CommunityBookmarkService service = new CommunityBookmarkService(
        postRepository, bookmarkRepository, actorResolver, responseMapper
    );

    @Test
    void bookmarkIsIdempotentAndReturnsBookmarkedPost() {
        CommunityActor actor = new CommunityActor(user(1L));
        CommunityPost post = post(actor.user(), 10L);
        CommunityPostResponse expected = mock(CommunityPostResponse.class);
        when(actorResolver.require(null)).thenReturn(actor);
        when(postRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(post));
        when(responseMapper.post(post, actor)).thenReturn(expected);

        CommunityPostResponse response = service.bookmark(null, 10L);

        assertThat(response).isSameAs(expected);
        verify(bookmarkRepository).insertIgnore(10L, 1L);
    }

    @Test
    void existingBookmarkIsNotInsertedAgain() {
        CommunityActor actor = new CommunityActor(user(1L));
        CommunityPost post = post(actor.user(), 10L);
        CommunityPostBookmark existing = new CommunityPostBookmark(post, actor.user());
        when(actorResolver.require(null)).thenReturn(actor);
        when(postRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(post));

        service.bookmark(null, 10L);

        verify(bookmarkRepository).insertIgnore(10L, 1L);
    }

    @Test
    void deleteBookmarkIsIdempotent() {
        CommunityActor actor = new CommunityActor(user(1L));
        CommunityPost post = post(actor.user(), 10L);
        CommunityPostBookmark existing = new CommunityPostBookmark(post, actor.user());
        when(actorResolver.require(null)).thenReturn(actor);
        when(bookmarkRepository.findByPostIdAndUserId(10L, 1L)).thenReturn(Optional.of(existing));

        service.deleteBookmark(null, 10L);

        verify(bookmarkRepository).delete(existing);
    }

    private UserAccount user(Long id) {
        UserAccount user = new UserAccount(
            "sub-" + id, id + "@example.com", true, "user-" + id, "User", null, Instant.now()
        );
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private CommunityPost post(UserAccount author, Long id) {
        CommunityPost post = new CommunityPost(
            CommunityCategory.FREE, author, "title", null, "content", 1
        );
        ReflectionTestUtils.setField(post, "id", id);
        return post;
    }
}
