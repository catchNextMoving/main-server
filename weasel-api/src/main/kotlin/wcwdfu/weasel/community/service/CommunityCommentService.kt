package wcwdfu.weasel.community.service

import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.community.api.request.CreateCommunityCommentRequest
import wcwdfu.weasel.community.api.response.CommunityCommentResponse
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.infra.CommunityCommentRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository
import java.util.function.Supplier

@Service
class CommunityCommentService(
    private val postRepository: CommunityPostRepository,
    private val commentRepository: CommunityCommentRepository,
    private val actorResolver: CommunityActorResolver,
    private val authorizationPolicy: CommunityAuthorizationPolicy,
    private val validator: CommunityContentValidator,
    private val responseMapper: CommunityResponseMapper,
    private val auditService: CommunityAuditService
) {
    @Transactional(readOnly = true)
    fun comments(principal: OAuth2User?, postId: Long?): MutableList<CommunityCommentResponse>? {
        activePost(postId)
        return responseMapper.comments(
            commentRepository.findAllByPostIdOrderByCreatedAtAscIdAsc(postId),
            actorResolver.optional(principal)
        )
    }

    @Transactional
    fun createComment(
        principal: OAuth2User?,
        postId: Long,
        request: CreateCommunityCommentRequest
    ): CommunityCommentResponse? {
        val actor = actorResolver.require(principal)
        val post = lockedPost(postId)
        var rootParent: CommunityComment? = null
        var depth: Short = 0
        if (request.parentCommentId != null) {
            val requestedParent = lockedComment(request.parentCommentId)
            if (postId != requestedParent.post!!.id) {
                throw CommunityApiException(
                    HttpStatus.BAD_REQUEST,
                    "COMMUNITY_COMMENT_PARENT_MISMATCH",
                    "같은 게시글의 댓글에만 답글을 작성할 수 있습니다."
                )
            }
            if (requestedParent.deleted) {
                throw CommunityApiException(
                    HttpStatus.CONFLICT,
                    "COMMUNITY_COMMENT_PARENT_DELETED",
                    "삭제된 댓글에는 답글을 작성할 수 없습니다."
                )
            }
            rootParent = if (requestedParent.depth.toInt() == 0)
                requestedParent
            else
                requestedParent.parentComment
            depth = 1
        }
        val comment: CommunityComment = commentRepository.save<CommunityComment>(
            wcwdfu.weasel.community.domain.CommunityComment(
                post, rootParent, actor.user, depth, validator.comment(request.content)
            )
        )
        post.incrementCommentCount()
        auditService.record(actor, "COMMENT", comment.id, "CREATE", null, "active")
        return responseMapper.comment(comment, actor)
    }

    @Transactional
    fun updateComment(principal: OAuth2User?, commentId: Long?, content: String?): CommunityCommentResponse? {
        val actor = actorResolver.require(principal)
        val comment = lockedCommentOnActivePost(commentId)
        authorizationPolicy.requireCanManage(actor, comment.author!!)
        if (comment.deleted) throw CommunityExceptions.commentDeleted()
        val before = comment.content
        comment.updateContent(validator.comment(content))
        auditService.record(actor, "COMMENT", commentId, "UPDATE", before, comment.content)
        return responseMapper.comment(comment, actor)
    }

    @Transactional
    fun deleteComment(principal: OAuth2User?, commentId: Long?) {
        val actor = actorResolver.require(principal)
        val comment = lockedCommentOnActivePost(commentId)
        authorizationPolicy.requireCanManage(actor, comment.author!!)
        if (comment.deleted) return
        val before = comment.content
        comment.delete()
        comment.post!!.decrementCommentCount()
        auditService.record(actor, "COMMENT", commentId, "DELETE", before, null)
    }

    private fun lockedCommentOnActivePost(id: Long?): CommunityComment {
        val postId = commentRepository.findPostIdById(id)
            .orElseThrow<CommunityApiException>(Supplier { CommunityExceptions.commentNotFound() })
        lockedPost(postId)
        return lockedComment(id)
    }

    private fun activePost(id: Long?): CommunityPost? {
        return postRepository.findByIdAndDeletedAtIsNull(id)
            .orElseThrow<CommunityApiException>(Supplier { CommunityExceptions.postNotFound() })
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
