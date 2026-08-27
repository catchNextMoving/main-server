package wcwdfu.weasel.community.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.community.api.response.CommunityCommentListResponse;
import wcwdfu.weasel.community.api.response.CommunityPostListResponse;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityReactionType;
import wcwdfu.weasel.community.infra.CommunityCommentRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection;

@Service
public class CommunityMyActivityService {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 50;

    private final CommunityPostRepository postRepository;
    private final CommunityCommentRepository commentRepository;
    private final CommunityActorResolver actorResolver;
    private final CommunityResponseMapper responseMapper;

    public CommunityMyActivityService(
        CommunityPostRepository postRepository,
        CommunityCommentRepository commentRepository,
        CommunityActorResolver actorResolver,
        CommunityResponseMapper responseMapper
    ) {
        this.postRepository = postRepository;
        this.commentRepository = commentRepository;
        this.actorResolver = actorResolver;
        this.responseMapper = responseMapper;
    }

    @Transactional(readOnly = true)
    public CommunityPostListResponse authoredPosts(
        OAuth2User principal, Integer pageValue, Integer sizeValue
    ) {
        CommunityActor actor = actorResolver.require(principal);
        PageRequest pageable = pageable(pageValue, sizeValue);
        return postList(postRepository.findAuthoredSummaries(actor.userId(), pageable), actor, pageable);
    }

    @Transactional(readOnly = true)
    public CommunityCommentListResponse authoredComments(
        OAuth2User principal, Integer pageValue, Integer sizeValue
    ) {
        CommunityActor actor = actorResolver.require(principal);
        PageRequest pageable = pageable(pageValue, sizeValue);
        return commentList(commentRepository.findAuthoredComments(actor.userId(), pageable), actor, pageable);
    }

    @Transactional(readOnly = true)
    public CommunityPostListResponse likedPosts(
        OAuth2User principal, Integer pageValue, Integer sizeValue
    ) {
        CommunityActor actor = actorResolver.require(principal);
        PageRequest pageable = pageable(pageValue, sizeValue);
        return postList(postRepository.findReactedSummaries(
            actor.userId(), CommunityReactionType.LIKE, pageable
        ), actor, pageable);
    }

    @Transactional(readOnly = true)
    public CommunityCommentListResponse likedComments(
        OAuth2User principal, Integer pageValue, Integer sizeValue
    ) {
        CommunityActor actor = actorResolver.require(principal);
        PageRequest pageable = pageable(pageValue, sizeValue);
        return commentList(commentRepository.findReactedComments(
            actor.userId(), CommunityReactionType.LIKE, pageable
        ), actor, pageable);
    }

    @Transactional(readOnly = true)
    public CommunityPostListResponse bookmarkedPosts(
        OAuth2User principal, Integer pageValue, Integer sizeValue
    ) {
        CommunityActor actor = actorResolver.require(principal);
        PageRequest pageable = pageable(pageValue, sizeValue);
        return postList(postRepository.findBookmarkedSummaries(actor.userId(), pageable), actor, pageable);
    }

    private CommunityPostListResponse postList(
        Page<CommunityPostSummaryProjection> result,
        CommunityActor actor,
        PageRequest pageable
    ) {
        return new CommunityPostListResponse(
            responseMapper.summaries(result.getContent(), actor),
            pageable.getPageNumber() + 1,
            pageable.getPageSize(),
            result.getTotalElements(),
            result.getTotalPages()
        );
    }

    private CommunityCommentListResponse commentList(
        Page<CommunityComment> result,
        CommunityActor actor,
        PageRequest pageable
    ) {
        return new CommunityCommentListResponse(
            responseMapper.comments(result.getContent(), actor),
            pageable.getPageNumber() + 1,
            pageable.getPageSize(),
            result.getTotalElements(),
            result.getTotalPages()
        );
    }

    private PageRequest pageable(Integer pageValue, Integer sizeValue) {
        int page = pageValue == null ? 1 : Math.max(1, pageValue);
        int size = sizeValue == null ? DEFAULT_PAGE_SIZE : Math.max(1, Math.min(MAX_PAGE_SIZE, sizeValue));
        return PageRequest.of(page - 1, size);
    }
}
