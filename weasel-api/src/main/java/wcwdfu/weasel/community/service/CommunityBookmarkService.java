package wcwdfu.weasel.community.service;

import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;

@Service
public class CommunityBookmarkService {

    private final CommunityPostRepository postRepository;
    private final CommunityPostBookmarkRepository bookmarkRepository;
    private final CommunityActorResolver actorResolver;
    private final CommunityResponseMapper responseMapper;

    public CommunityBookmarkService(
        CommunityPostRepository postRepository,
        CommunityPostBookmarkRepository bookmarkRepository,
        CommunityActorResolver actorResolver,
        CommunityResponseMapper responseMapper
    ) {
        this.postRepository = postRepository;
        this.bookmarkRepository = bookmarkRepository;
        this.actorResolver = actorResolver;
        this.responseMapper = responseMapper;
    }

    @Transactional
    public CommunityPostResponse bookmark(OAuth2User principal, Long postId) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityPost post = activePost(postId);
        bookmarkRepository.insertIgnore(postId, actor.userId());
        return responseMapper.post(post, actor);
    }

    @Transactional
    public void deleteBookmark(OAuth2User principal, Long postId) {
        CommunityActor actor = actorResolver.require(principal);
        bookmarkRepository.findByPostIdAndUserId(postId, actor.userId())
            .ifPresent(bookmarkRepository::delete);
    }

    private CommunityPost activePost(Long postId) {
        return postRepository.findByIdAndDeletedAtIsNull(postId).orElseThrow(CommunityExceptions::postNotFound);
    }
}
