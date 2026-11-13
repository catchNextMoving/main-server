package wcwdfu.weasel.community.service

import kotlin.math.min
import kotlin.math.max
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.community.api.response.CommunityCommentListResponse
import wcwdfu.weasel.community.api.response.CommunityPostListResponse
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityReactionType
import wcwdfu.weasel.community.infra.CommunityCommentRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection

@Service
class CommunityMyActivityService(
    private val postRepository: CommunityPostRepository,
    private val commentRepository: CommunityCommentRepository,
    private val actorResolver: CommunityActorResolver,
    private val responseMapper: CommunityResponseMapper
) {
    @Transactional(readOnly = true)
    fun authoredPosts(
        principal: OAuth2User?, pageValue: Int?, sizeValue: Int?
    ): CommunityPostListResponse {
        val actor = actorResolver.require(principal)
        val pageable = pageable(pageValue, sizeValue)
        return postList(postRepository.findAuthoredSummaries(actor.userId(), pageable), actor, pageable)
    }

    @Transactional(readOnly = true)
    fun authoredComments(
        principal: OAuth2User?, pageValue: Int?, sizeValue: Int?
    ): CommunityCommentListResponse {
        val actor = actorResolver.require(principal)
        val pageable = pageable(pageValue, sizeValue)
        return commentList(commentRepository.findAuthoredComments(actor.userId(), pageable), actor, pageable)
    }

    @Transactional(readOnly = true)
    fun likedPosts(
        principal: OAuth2User?, pageValue: Int?, sizeValue: Int?
    ): CommunityPostListResponse {
        val actor = actorResolver.require(principal)
        val pageable = pageable(pageValue, sizeValue)
        return postList(
            postRepository.findReactedSummaries(
                actor.userId(), CommunityReactionType.LIKE, pageable
            ), actor, pageable
        )
    }

    @Transactional(readOnly = true)
    fun likedComments(
        principal: OAuth2User?, pageValue: Int?, sizeValue: Int?
    ): CommunityCommentListResponse {
        val actor = actorResolver.require(principal)
        val pageable = pageable(pageValue, sizeValue)
        return commentList(
            commentRepository.findReactedComments(
                actor.userId(), CommunityReactionType.LIKE, pageable
            ), actor, pageable
        )
    }

    @Transactional(readOnly = true)
    fun bookmarkedPosts(
        principal: OAuth2User?, pageValue: Int?, sizeValue: Int?
    ): CommunityPostListResponse {
        val actor = actorResolver.require(principal)
        val pageable = pageable(pageValue, sizeValue)
        return postList(postRepository.findBookmarkedSummaries(actor.userId(), pageable), actor, pageable)
    }

    private fun postList(
        result: Page<CommunityPostSummaryProjection>,
        actor: CommunityActor?,
        pageable: PageRequest
    ): CommunityPostListResponse {
        return CommunityPostListResponse(
            responseMapper.summaries(result.getContent(), actor),
            pageable.getPageNumber() + 1,
            pageable.getPageSize(),
            result.getTotalElements(),
            result.getTotalPages()
        )
    }

    private fun commentList(
        result: Page<CommunityComment>,
        actor: CommunityActor?,
        pageable: PageRequest
    ): CommunityCommentListResponse {
        return CommunityCommentListResponse(
            responseMapper.comments(result.getContent(), actor),
            pageable.getPageNumber() + 1,
            pageable.getPageSize(),
            result.getTotalElements(),
            result.getTotalPages()
        )
    }

    private fun pageable(pageValue: Int?, sizeValue: Int?): PageRequest {
        val page = if (pageValue == null) 1 else max(1, pageValue)
        val size: Int = if (sizeValue == null) DEFAULT_PAGE_SIZE else max(1, min(MAX_PAGE_SIZE, sizeValue))
        return PageRequest.of(page - 1, size)
    }

    companion object {
        private const val DEFAULT_PAGE_SIZE = 10
        private const val MAX_PAGE_SIZE = 50
    }
}
