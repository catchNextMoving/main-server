package wcwdfu.weasel.community.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest;
import wcwdfu.weasel.community.api.request.UpdateCommunityPostRequest;
import wcwdfu.weasel.community.api.response.CommunityPostListResponse;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.infra.CommunityPostRepository;
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection;

@Service
public class CommunityPostService {
    private final CommunityPostRepository postRepository;
    private final CommunityActorResolver actorResolver;
    private final CommunityAuthorizationPolicy authorizationPolicy;
    private final CommunityContentValidator validator;
    private final CommunityPostContentService contentService;
    private final CommunityResponseMapper responseMapper;
    private final CommunityPostViewService viewService;
    private final CommunityAttachmentService attachmentService;
    private final CommunityAuditService auditService;

    public CommunityPostService(
        CommunityPostRepository postRepository,
        CommunityActorResolver actorResolver,
        CommunityAuthorizationPolicy authorizationPolicy,
        CommunityContentValidator validator,
        CommunityPostContentService contentService,
        CommunityResponseMapper responseMapper,
        CommunityPostViewService viewService,
        CommunityAttachmentService attachmentService,
        CommunityAuditService auditService
    ) {
        this.postRepository = postRepository;
        this.actorResolver = actorResolver;
        this.authorizationPolicy = authorizationPolicy;
        this.validator = validator;
        this.contentService = contentService;
        this.responseMapper = responseMapper;
        this.viewService = viewService;
        this.attachmentService = attachmentService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public CommunityPostListResponse posts(
        OAuth2User principal,
        String categoryValue,
        Integer pageValue,
        Integer sizeValue
    ) {
        CommunityCategory category = validator.category(categoryValue == null ? "free" : categoryValue);
        int page = pageValue == null ? 1 : Math.max(1, pageValue);
        int pageSize = sizeValue == null
            ? category.defaultPageSize()
            : Math.max(1, Math.min(category.defaultPageSize(), sizeValue));
        PageRequest pageable = PageRequest.of(
            page - 1,
            pageSize,
            Sort.by(
                Sort.Order.desc("pinned"),
                Sort.Order.desc("createdAt"),
                Sort.Order.desc("id")
            )
        );
        Page<CommunityPostSummaryProjection> result = postRepository.findByCategoryAndDeletedAtIsNull(
            category,
            pageable,
            CommunityPostSummaryProjection.class
        );
        return new CommunityPostListResponse(
            responseMapper.summaries(result.getContent(), actorResolver.optional(principal)),
            page,
            pageSize,
            result.getTotalElements(),
            result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public CommunityPostResponse post(OAuth2User principal, Long postId) {
        viewService.recordView(postId);
        return responseMapper.post(activePost(postId), actorResolver.optional(principal));
    }

    @Transactional(readOnly = true)
    public CommunityPostResponse postForEdit(OAuth2User principal, Long postId) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityPost post = activePost(postId);
        authorizationPolicy.requireCanManage(actor, post.getAuthor());
        return responseMapper.post(post, actor);
    }

    @Transactional
    public CommunityPostResponse createPost(OAuth2User principal, CreateCommunityPostRequest request) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityCategory category = validator.category(request.category());
        authorizationPolicy.requireCanCreatePost(actor, category);
        CommunityPostContentService.ValidatedPostContents validated = contentService.validate(
            category,
            request.title(),
            request.contentDocument(),
            request.contentSchemaVersion(),
            request.noticeContents(),
            request.attachmentIds()
        );
        CommunityPost post = category == CommunityCategory.NOTICES
            ? postRepository.save(CommunityPost.notice(actor.user()))
            : postRepository.save(new CommunityPost(
                category,
                actor.user(),
                validated.general().title(),
                validated.general().contentDocument(),
                validated.general().contentText(),
                validated.general().contentSchemaVersion()
            ));
        contentService.saveNoticeContents(post, validated.notices());
        attachmentService.attachToPost(post, actor, request.attachmentIds());
        auditService.record(actor, "POST", post.getId(), "CREATE", null, category.apiValue());
        return responseMapper.post(post, actor);
    }

    @Transactional
    public CommunityPostResponse updatePost(OAuth2User principal, Long postId, UpdateCommunityPostRequest request) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityPost post = lockedPost(postId);
        authorizationPolicy.requireCanManage(actor, post.getAuthor());
        CommunityPostContentService.ValidatedPostContents validated = contentService.validate(
            post.getCategory(),
            request.title(),
            request.contentDocument(),
            request.contentSchemaVersion(),
            request.noticeContents(),
            request.attachmentIds()
        );
        String before = post.getCategory() == CommunityCategory.NOTICES ? "notice" : post.getTitle();
        if (post.getCategory() == CommunityCategory.NOTICES) {
            contentService.replaceNoticeContents(post, validated.notices());
        } else {
            CommunityRichTextValidator.ValidatedRichText content = validated.general();
            post.updateContent(
                content.title(), content.contentDocument(), content.contentText(), content.contentSchemaVersion()
            );
        }
        attachmentService.replacePostAttachments(post, actor, request.attachmentIds());
        String after = post.getCategory() == CommunityCategory.NOTICES ? "notice" : post.getTitle();
        auditService.record(actor, "POST", postId, "UPDATE", before, after);
        return responseMapper.post(post, actor);
    }

    @Transactional
    public void deletePost(OAuth2User principal, Long postId) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityPost post = lockedPost(postId);
        authorizationPolicy.requireCanManage(actor, post.getAuthor());
        post.delete();
        auditService.record(actor, "POST", postId, "DELETE", "active", "deleted");
    }

    @Transactional
    public CommunityPostResponse pinPost(OAuth2User principal, Long postId, boolean pinned) {
        CommunityActor actor = actorResolver.require(principal);
        CommunityPost post = lockedPost(postId);
        authorizationPolicy.requireCanPin(actor, post.getCategory());
        boolean before = post.isPinned();
        post.setPinned(pinned);
        auditService.record(actor, "POST", postId, "PIN", String.valueOf(before), String.valueOf(pinned));
        return responseMapper.post(post, actor);
    }

    private CommunityPost activePost(Long id) {
        return postRepository.findByIdAndDeletedAtIsNull(id).orElseThrow(CommunityExceptions::postNotFound);
    }

    private CommunityPost lockedPost(Long id) {
        return postRepository.findActiveByIdForUpdate(id).orElseThrow(CommunityExceptions::postNotFound);
    }
}
