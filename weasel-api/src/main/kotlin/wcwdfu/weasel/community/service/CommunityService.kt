package wcwdfu.weasel.community.service

import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Service
import wcwdfu.weasel.community.api.request.CreateCommunityCommentRequest
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest
import wcwdfu.weasel.community.api.request.UpdateCommunityPostRequest
import wcwdfu.weasel.community.api.response.CommunityCommentListResponse
import wcwdfu.weasel.community.api.response.CommunityCommentResponse
import wcwdfu.weasel.community.api.response.CommunityPostListResponse
import wcwdfu.weasel.community.api.response.CommunityPostResponse

@Service
class CommunityService(
    private val postService: CommunityPostService,
    private val commentService: CommunityCommentService,
    private val reactionService: CommunityReactionService,
    private val bookmarkService: CommunityBookmarkService,
    private val myActivityService: CommunityMyActivityService
) {
    fun posts(
        principal: OAuth2User?,
        category: String?,
        page: Int?,
        size: Int?
    ): CommunityPostListResponse? { return postService.posts(principal, category, page, size) }

    fun post(principal: OAuth2User?, postId: Long?): CommunityPostResponse? {
        return postService.post(principal, postId)
    }

    fun postForEdit(principal: OAuth2User?, postId: Long?): CommunityPostResponse? {
        return postService.postForEdit(principal, postId)
    }

    fun createPost(principal: OAuth2User?, request: CreateCommunityPostRequest): CommunityPostResponse? {
        return postService.createPost(principal, request)
    }

    fun updatePost(principal: OAuth2User?, postId: Long?, request: UpdateCommunityPostRequest): CommunityPostResponse? {
        return postService.updatePost(principal, postId, request)
    }

    fun deletePost(principal: OAuth2User?, postId: Long?) { postService.deletePost(principal, postId) }

    fun pinPost(principal: OAuth2User?, postId: Long?, pinned: Boolean): CommunityPostResponse? {
        return postService.pinPost(principal, postId, pinned)
    }

    fun reactToPost(principal: OAuth2User?, postId: Long?, reaction: String?): CommunityPostResponse? {
        return reactionService.reactToPost(principal, postId, reaction)
    }

    fun deletePostReaction(principal: OAuth2User?, postId: Long?) {
        reactionService.deletePostReaction(principal, postId)
    }

    fun bookmarkPost(principal: OAuth2User?, postId: Long?): CommunityPostResponse? {
        return bookmarkService.bookmark(principal, postId)
    }

    fun deletePostBookmark(principal: OAuth2User?, postId: Long?) { bookmarkService.deleteBookmark(principal, postId) }

    fun comments(principal: OAuth2User?, postId: Long?): MutableList<CommunityCommentResponse>? {
        return commentService.comments(principal, postId)
    }

    fun createComment(
        principal: OAuth2User?,
        postId: Long?,
        request: CreateCommunityCommentRequest
    ): CommunityCommentResponse? { return commentService.createComment(principal, postId!!, request) }

    fun updateComment(principal: OAuth2User?, commentId: Long?, content: String?): CommunityCommentResponse? {
        return commentService.updateComment(principal, commentId, content)
    }

    fun deleteComment(principal: OAuth2User?, commentId: Long?) { commentService.deleteComment(principal, commentId) }

    fun reactToComment(principal: OAuth2User?, commentId: Long?, reaction: String?): CommunityCommentResponse? {
        return reactionService.reactToComment(principal, commentId, reaction)
    }

    fun deleteCommentReaction(principal: OAuth2User?, commentId: Long?) {
        reactionService.deleteCommentReaction(principal, commentId)
    }

    fun myPosts(principal: OAuth2User?, page: Int?, size: Int?): CommunityPostListResponse? {
        return myActivityService.authoredPosts(principal, page, size)
    }

    fun myComments(principal: OAuth2User?, page: Int?, size: Int?): CommunityCommentListResponse? {
        return myActivityService.authoredComments(principal, page, size)
    }

    fun myLikedPosts(principal: OAuth2User?, page: Int?, size: Int?): CommunityPostListResponse? {
        return myActivityService.likedPosts(principal, page, size)
    }

    fun myLikedComments(principal: OAuth2User?, page: Int?, size: Int?): CommunityCommentListResponse? {
        return myActivityService.likedComments(principal, page, size)
    }

    fun myBookmarkedPosts(principal: OAuth2User?, page: Int?, size: Int?): CommunityPostListResponse? {
        return myActivityService.bookmarkedPosts(principal, page, size)
    }
}
