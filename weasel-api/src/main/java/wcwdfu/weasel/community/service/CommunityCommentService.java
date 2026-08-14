package wcwdfu.weasel.community.service;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.community.api.request.CreateCommunityCommentRequest;
import wcwdfu.weasel.community.api.response.CommunityCommentResponse;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.infra.CommunityCommentRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;

@Service
public class CommunityCommentService {
    private final CommunityPostRepository postRepository;
    private final CommunityCommentRepository commentRepository;
    private final CommunityActorResolver actorResolver;
    private final CommunityAuthorizationPolicy authorizationPolicy;
    private final CommunityContentValidator validator;
    private final CommunityResponseMapper responseMapper;
    private final CommunityAuditService auditService;

    public CommunityCommentService(
        CommunityPostRepository postRepository,
        CommunityCommentRepository commentRepository,
        CommunityActorResolver actorResolver,
        CommunityAuthorizationPolicy authorizationPolicy,
        CommunityContentValidator validator,
        CommunityResponseMapper responseMapper,
        CommunityAuditService auditService
    ) {
        this.postRepository = postRepository;
        this.commentRepository = commentRepository;
        this.actorResolver = actorResolver;
        this.authorizationPolicy = authorizationPolicy;
        this.validator = validator;
        this.responseMapper = responseMapper;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<CommunityCommentResponse> comments(OAuth2User principal, Long postId) {
        activePost(postId);
        return responseMapper.comments(
            commentRepository.findAllByPostIdOrderByCreatedAtAscIdAsc(postId),
            actorResolver.optional(principal)
        );
    }

    @Transactional
    public CommunityCommentResponse createComment(
        OAuth2User principal,
        Long postId,
        CreateCommunityCommentRequest request
    ) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityPost post = lockedPost(postId);
        CommunityComment rootParent = null;
        short depth = 0;
        if (request.parentCommentId() != null) {
            CommunityComment requestedParent = lockedComment(request.parentCommentId());
            if (!postId.equals(requestedParent.getPost().getId())) {
                throw new CommunityApiException(
                    HttpStatus.BAD_REQUEST,
                    "COMMUNITY_COMMENT_PARENT_MISMATCH",
                    "같은 게시글의 댓글에만 답글을 작성할 수 있습니다."
                );
            }
            if (requestedParent.isDeleted()) {
                throw new CommunityApiException(
                    HttpStatus.CONFLICT,
                    "COMMUNITY_COMMENT_PARENT_DELETED",
                    "삭제된 댓글에는 답글을 작성할 수 없습니다."
                );
            }
            rootParent = requestedParent.getDepth() == 0
                ? requestedParent
                : requestedParent.getParentComment();
            depth = 1;
        }
        CommunityComment comment = commentRepository.save(new CommunityComment(
            post, rootParent, actor.user(), depth, validator.comment(request.content())
        ));
        post.incrementCommentCount();
        auditService.record(actor, "COMMENT", comment.getId(), "CREATE", null, "active");
        return responseMapper.comment(comment, actor);
    }

    @Transactional
    public CommunityCommentResponse updateComment(OAuth2User principal, Long commentId, String content) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityComment comment = lockedComment(commentId);
        authorizationPolicy.requireCanManage(actor, comment.getAuthor());
        if (comment.isDeleted()) throw CommunityExceptions.commentDeleted();
        String before = comment.getContent();
        comment.updateContent(validator.comment(content));
        auditService.record(actor, "COMMENT", commentId, "UPDATE", before, comment.getContent());
        return responseMapper.comment(comment, actor);
    }

    @Transactional
    public void deleteComment(OAuth2User principal, Long commentId) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityComment snapshot = commentRepository.findWithAuthorById(commentId)
            .orElseThrow(CommunityExceptions::commentNotFound);
        CommunityPost post = lockedPost(snapshot.getPost().getId());
        CommunityComment comment = lockedComment(commentId);
        authorizationPolicy.requireCanManage(actor, comment.getAuthor());
        if (comment.isDeleted()) return;
        String before = comment.getContent();
        comment.delete();
        post.decrementCommentCount();
        auditService.record(actor, "COMMENT", commentId, "DELETE", before, null);
    }

    private CommunityPost activePost(Long id) {
        return postRepository.findByIdAndDeletedAtIsNull(id).orElseThrow(CommunityExceptions::postNotFound);
    }

    private CommunityPost lockedPost(Long id) {
        return postRepository.findActiveByIdForUpdate(id).orElseThrow(CommunityExceptions::postNotFound);
    }

    private CommunityComment lockedComment(Long id) {
        return commentRepository.findByIdForUpdate(id).orElseThrow(CommunityExceptions::commentNotFound);
    }
}
