package wcwdfu.weasel.community.service

import kotlin.math.min
import kotlin.math.max
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest
import wcwdfu.weasel.community.api.request.UpdateCommunityPostRequest
import wcwdfu.weasel.community.api.response.CommunityPostListResponse
import wcwdfu.weasel.community.api.response.CommunityPostResponse
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.infra.CommunityPostRepository
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection
import java.util.function.Supplier

@Service
class CommunityPostService(
    private val postRepository: CommunityPostRepository,
    private val actorResolver: CommunityActorResolver,
    private val authorizationPolicy: CommunityAuthorizationPolicy,
    private val validator: CommunityContentValidator,
    private val contentService: CommunityPostContentService,
    private val responseMapper: CommunityResponseMapper,
    private val viewService: CommunityPostViewService,
    private val attachmentService: CommunityAttachmentService,
    private val auditService: CommunityAuditService
) {
    @Transactional(readOnly = true)
    fun posts(
        principal: OAuth2User?,
        categoryValue: String?,
        pageValue: Int?,
        sizeValue: Int?
    ): CommunityPostListResponse {
        val category = validator.category(if (categoryValue == null) "free" else categoryValue)
        val page = if (pageValue == null) 1 else max(1, pageValue)
        val pageSize = if (sizeValue == null)
            category.defaultPageSize()
        else max(1, min(category.defaultPageSize(), sizeValue))
        val pageable = PageRequest.of(
            page - 1,
            pageSize,
            Sort.by(
                Sort.Order.desc("pinned"),
                Sort.Order.desc("createdAt"),
                Sort.Order.desc("id")
            )
        )
        val result = postRepository.findByCategoryAndDeletedAtIsNull<CommunityPostSummaryProjection>(
            category,
            pageable,
            CommunityPostSummaryProjection::class.java
        )
        return CommunityPostListResponse(
            responseMapper.summaries(result.getContent(), actorResolver.optional(principal)),
            page,
            pageSize,
            result.getTotalElements(),
            result.getTotalPages()
        )
    }

    @Transactional(readOnly = true)
    fun post(principal: OAuth2User?, postId: Long?): CommunityPostResponse? {
        viewService.recordView(postId)
        return responseMapper.post(activePost(postId), actorResolver.optional(principal))
    }

    @Transactional(readOnly = true)
    fun postForEdit(principal: OAuth2User?, postId: Long?): CommunityPostResponse? {
        val actor = actorResolver.require(principal)
        val post = activePost(postId)
        authorizationPolicy.requireCanManage(actor, post.author!!)
        return responseMapper.post(post, actor)
    }

    @Transactional
    fun createPost(principal: OAuth2User?, request: CreateCommunityPostRequest): CommunityPostResponse? {
        val actor = actorResolver.require(principal)
        val category = validator.category(request.category!!)
        authorizationPolicy.requireCanCreatePost(actor, category)
        val validated = contentService.validate(
            category,
            request.title,
            request.contentDocument,
            request.contentSchemaVersion,
            request.noticeContents,
            request.attachmentIds
        )
        val post: CommunityPost = (if (category == wcwdfu.weasel.community.domain.CommunityCategory.NOTICES)
            postRepository.save<wcwdfu.weasel.community.domain.CommunityPost>(
                wcwdfu.weasel.community.domain.CommunityPost.notice(
                    actor.user
                )
            )
        else
            postRepository.save<wcwdfu.weasel.community.domain.CommunityPost>(
                wcwdfu.weasel.community.domain.CommunityPost(
                    category,
                    actor.user,
                    validated.general!!.title,
                    validated.general.contentDocument,
                    validated.general.contentText,
                    validated.general.contentSchemaVersion
                )
            ))
        contentService.saveNoticeContents(post, validated.notices!!)
        attachmentService.attachToPost(post, actor, request.attachmentIds)
        auditService.record(actor, "POST", post.id, "CREATE", null, category.apiValue())
        return responseMapper.post(post, actor)
    }

    @Transactional
    fun updatePost(principal: OAuth2User?, postId: Long?, request: UpdateCommunityPostRequest): CommunityPostResponse? {
        val actor = actorResolver.require(principal)
        val post = lockedPost(postId)
        authorizationPolicy.requireCanManage(actor, post.author!!)
        val validated = contentService.validate(
            post.category,
            request.title,
            request.contentDocument,
            request.contentSchemaVersion,
            request.noticeContents,
            request.attachmentIds
        )
        val before = if (post.category == CommunityCategory.NOTICES) "notice" else post.title
        if (post.category == CommunityCategory.NOTICES) {
            contentService.replaceNoticeContents(post, validated.notices!!)
        } else {
            val content = validated.general
            post.updateContent(
                content!!.title, content.contentDocument, content.contentText, content.contentSchemaVersion
            )
        }
        attachmentService.replacePostAttachments(post, actor, request.attachmentIds)
        val after = if (post.category == CommunityCategory.NOTICES) "notice" else post.title
        auditService.record(actor, "POST", postId, "UPDATE", before, after)
        return responseMapper.post(post, actor)
    }

    @Transactional
    fun deletePost(principal: OAuth2User?, postId: Long?) {
        val actor = actorResolver.require(principal)
        val post = lockedPost(postId)
        authorizationPolicy.requireCanManage(actor, post.author!!)
        post.delete()
        auditService.record(actor, "POST", postId, "DELETE", "active", "deleted")
    }

    @Transactional
    fun pinPost(principal: OAuth2User?, postId: Long?, pinned: Boolean): CommunityPostResponse? {
        val actor = actorResolver.require(principal)
        val post = lockedPost(postId)
        authorizationPolicy.requireCanPin(actor, post.category)
        val before = post.pinned
        post.pinned = pinned
        auditService.record(actor, "POST", postId, "PIN", before.toString(), pinned.toString())
        return responseMapper.post(post, actor)
    }

    private fun activePost(id: Long?): CommunityPost {
        return postRepository.findByIdAndDeletedAtIsNull(id)
            .orElseThrow<CommunityApiException>(Supplier { CommunityExceptions.postNotFound() })
    }

    private fun lockedPost(id: Long?): CommunityPost {
        return postRepository.findActiveByIdForUpdate(id)
            .orElseThrow<CommunityApiException>(Supplier { CommunityExceptions.postNotFound() })
    }
}
