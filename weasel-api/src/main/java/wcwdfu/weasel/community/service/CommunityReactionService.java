package wcwdfu.weasel.community.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.community.api.response.CommunityCommentResponse;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityCommentReaction;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityPostReaction;
import wcwdfu.weasel.community.domain.CommunityReactionType;
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository;
import wcwdfu.weasel.community.infra.CommunityCommentRepository;
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;

@Service
public class CommunityReactionService {
    private final CommunityPostRepository postRepository;
    private final CommunityCommentRepository commentRepository;
    private final CommunityPostReactionRepository postReactionRepository;
    private final CommunityCommentReactionRepository commentReactionRepository;
    private final CommunityActorResolver actorResolver;
    private final CommunityContentValidator validator;
    private final CommunityResponseMapper responseMapper;

    public CommunityReactionService(
        CommunityPostRepository postRepository,
        CommunityCommentRepository commentRepository,
        CommunityPostReactionRepository postReactionRepository,
        CommunityCommentReactionRepository commentReactionRepository,
        CommunityActorResolver actorResolver,
        CommunityContentValidator validator,
        CommunityResponseMapper responseMapper
    ) {
        this.postRepository = postRepository;
        this.commentRepository = commentRepository;
        this.postReactionRepository = postReactionRepository;
        this.commentReactionRepository = commentReactionRepository;
        this.actorResolver = actorResolver;
        this.validator = validator;
        this.responseMapper = responseMapper;
    }

    @Transactional
    public CommunityPostResponse reactToPost(OAuth2User principal, Long postId, String reactionValue) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityPost post = lockedPost(postId);
        if (post.getCategory() == CommunityCategory.NOTICES) {
            throw new CommunityApiException(
                HttpStatus.CONFLICT,
                "COMMUNITY_POST_REACTION_NOT_ALLOWED",
                "운영자의 글에는 반응할 수 없습니다."
            );
        }
        CommunityReactionType requested = validator.reaction(reactionValue);
        CommunityPostReaction existing = postReactionRepository
            .findForUpdateByPostIdAndUserId(postId, actor.userId()).orElse(null);
        CommunityReactionType previous = existing == null ? null : existing.getReactionType();
        CommunityReactionType next = previous == requested ? null : requested;
        if (existing == null) {
            postReactionRepository.save(new CommunityPostReaction(post, actor.user(), requested));
        } else if (next == null) {
            postReactionRepository.delete(existing);
        } else {
            existing.changeTo(next);
        }
        post.changeReactionCounts(previous, next);
        return responseMapper.post(post, actor);
    }

    @Transactional
    public void deletePostReaction(OAuth2User principal, Long postId) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityPost post = lockedPost(postId);
        CommunityPostReaction existing = postReactionRepository
            .findForUpdateByPostIdAndUserId(postId, actor.userId()).orElse(null);
        if (existing == null) return;
        post.changeReactionCounts(existing.getReactionType(), null);
        postReactionRepository.delete(existing);
    }

    @Transactional
    public CommunityCommentResponse reactToComment(OAuth2User principal, Long commentId, String reactionValue) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityComment comment = lockedComment(commentId);
        if (comment.isDeleted()) throw CommunityExceptions.commentDeleted();
        if (comment.getPost().isDeleted()) throw CommunityExceptions.postNotFound();
        CommunityReactionType requested = validator.reaction(reactionValue);
        CommunityCommentReaction existing = commentReactionRepository
            .findForUpdateByCommentIdAndUserId(commentId, actor.userId()).orElse(null);
        CommunityReactionType previous = existing == null ? null : existing.getReactionType();
        CommunityReactionType next = previous == requested ? null : requested;
        if (existing == null) {
            commentReactionRepository.save(new CommunityCommentReaction(comment, actor.user(), requested));
        } else if (next == null) {
            commentReactionRepository.delete(existing);
        } else {
            existing.changeTo(next);
        }
        comment.changeReactionCounts(previous, next);
        return responseMapper.comment(comment, actor);
    }

    @Transactional
    public void deleteCommentReaction(OAuth2User principal, Long commentId) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityComment comment = lockedComment(commentId);
        if (comment.isDeleted()) throw CommunityExceptions.commentDeleted();
        CommunityCommentReaction existing = commentReactionRepository
            .findForUpdateByCommentIdAndUserId(commentId, actor.userId()).orElse(null);
        if (existing == null) return;
        comment.changeReactionCounts(existing.getReactionType(), null);
        commentReactionRepository.delete(existing);
    }

    private CommunityPost lockedPost(Long id) {
        return postRepository.findActiveByIdForUpdate(id).orElseThrow(CommunityExceptions::postNotFound);
    }

    private CommunityComment lockedComment(Long id) {
        return commentRepository.findByIdForUpdate(id).orElseThrow(CommunityExceptions::commentNotFound);
    }
}
