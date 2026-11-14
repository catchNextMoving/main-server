package wcwdfu.weasel.community.service

import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityCommentReaction
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostReaction

import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.community.api.response.CommunityCommentResponse
import wcwdfu.weasel.community.api.response.CommunityPostResponse
import wcwdfu.weasel.community.domain.*
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository
import wcwdfu.weasel.community.infra.CommunityCommentRepository
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository
import java.util.function.Supplier

@Service
class CommunityReactionService(
    private val postRepository: CommunityPostRepository,
    private val commentRepository: CommunityCommentRepository,
    private val postReactionRepository: CommunityPostReactionRepository,
    private val commentReactionRepository: CommunityCommentReactionRepository,
    private val actorResolver: CommunityActorResolver,
    private val validator: CommunityContentValidator,
    private val responseMapper: CommunityResponseMapper
) {
    @Transactional
    fun reactToPost(principal: OAuth2User?, postId: Long?, reactionValue: String?): CommunityPostResponse? {
        val actor = actorResolver.require(principal)
        val post = lockedPost(postId)
        if (post.category == CommunityCategory.NOTICES) {
            throw CommunityApiException(
                HttpStatus.CONFLICT,
                "COMMUNITY_POST_REACTION_NOT_ALLOWED",
                "운영자의 글에는 반응할 수 없습니다."
            )
        }
        val requested = validator.reaction(reactionValue!!)
        val existing = postReactionRepository
            .findForUpdateByPostIdAndUserId(postId, actor.userId()).orElse(null)
        val previous = if (existing == null) null else existing.reactionType
        val next = if (previous == requested) null else requested
        if (existing == null) {
            postReactionRepository.save<CommunityPostReaction>(CommunityPostReaction(post, actor.user, requested))
        } else if (next == null) {
            postReactionRepository.delete(existing)
        } else {
            existing.changeTo(next)
        }
        post.changeReactionCounts(previous, next)
        return responseMapper.post(post, actor)
    }

    @Transactional
    fun deletePostReaction(principal: OAuth2User?, postId: Long?) {
        val actor = actorResolver.require(principal)
        val post = lockedPost(postId)
        val existing = postReactionRepository
            .findForUpdateByPostIdAndUserId(postId, actor.userId()).orElse(null)
        if (existing == null) return
        post.changeReactionCounts(existing.reactionType, null)
        postReactionRepository.delete(existing)
    }

    @Transactional
    fun reactToComment(principal: OAuth2User?, commentId: Long?, reactionValue: String?): CommunityCommentResponse? {
        val actor = actorResolver.require(principal)
        val comment = lockedComment(commentId)
        if (comment.deleted) throw CommunityExceptions.commentDeleted()
        if (comment.post!!.deleted) throw CommunityExceptions.postNotFound()
        val requested = validator.reaction(reactionValue!!)
        val existing = commentReactionRepository
            .findForUpdateByCommentIdAndUserId(commentId, actor.userId()).orElse(null)
        val previous = if (existing == null) null else existing.reactionType
        val next = if (previous == requested) null else requested
        if (existing == null) {
            commentReactionRepository.save<CommunityCommentReaction>(
                CommunityCommentReaction(
                    comment,
                    actor.user,
                    requested
                )
            )
        } else if (next == null) {
            commentReactionRepository.delete(existing)
        } else {
            existing.changeTo(next)
        }
        comment.changeReactionCounts(previous, next)
        return responseMapper.comment(comment, actor)
    }

    @Transactional
    fun deleteCommentReaction(principal: OAuth2User?, commentId: Long?) {
        val actor = actorResolver.require(principal)
        val comment = lockedComment(commentId)
        if (comment.deleted) throw CommunityExceptions.commentDeleted()
        val existing = commentReactionRepository
            .findForUpdateByCommentIdAndUserId(commentId, actor.userId()).orElse(null)
        if (existing == null) return
        comment.changeReactionCounts(existing.reactionType, null)
        commentReactionRepository.delete(existing)
    }

    private fun lockedPost(id: Long?): CommunityPost {
        return postRepository.findActiveByIdForUpdate(id)
            .orElseThrow<CommunityApiException>(Supplier { CommunityExceptions.postNotFound() })
    }

    private fun lockedComment(id: Long?): CommunityComment {
        return commentRepository.findByIdForUpdate(id)
            .orElseThrow<CommunityApiException>(Supplier { CommunityExceptions.commentNotFound() })
    }
}
