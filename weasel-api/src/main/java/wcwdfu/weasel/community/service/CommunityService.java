package wcwdfu.weasel.community.service;

import java.util.List;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.community.api.request.CreateCommunityCommentRequest;
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest;
import wcwdfu.weasel.community.api.request.UpdateCommunityPostRequest;
import wcwdfu.weasel.community.api.response.CommunityCommentResponse;
import wcwdfu.weasel.community.api.response.CommunityCommentListResponse;
import wcwdfu.weasel.community.api.response.CommunityPostListResponse;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;

@Service
public class CommunityService {
    private final CommunityPostService postService;
    private final CommunityCommentService commentService;
    private final CommunityReactionService reactionService;
    private final CommunityBookmarkService bookmarkService;
    private final CommunityMyActivityService myActivityService;

    public CommunityService(
        CommunityPostService postService,
        CommunityCommentService commentService,
        CommunityReactionService reactionService,
        CommunityBookmarkService bookmarkService,
        CommunityMyActivityService myActivityService
    ) {
        this.postService = postService;
        this.commentService = commentService;
        this.reactionService = reactionService;
        this.bookmarkService = bookmarkService;
        this.myActivityService = myActivityService;
    }

    public CommunityPostListResponse posts(
        OAuth2User principal,
        String category,
        Integer page,
        Integer size
    ) {
        return postService.posts(principal, category, page, size);
    }

    public CommunityPostResponse post(OAuth2User principal, Long postId) {
        return postService.post(principal, postId);
    }

    public CommunityPostResponse postForEdit(OAuth2User principal, Long postId) {
        return postService.postForEdit(principal, postId);
    }

    public CommunityPostResponse createPost(OAuth2User principal, CreateCommunityPostRequest request) {
        return postService.createPost(principal, request);
    }

    public CommunityPostResponse updatePost(OAuth2User principal, Long postId, UpdateCommunityPostRequest request) {
        return postService.updatePost(principal, postId, request);
    }

    public void deletePost(OAuth2User principal, Long postId) {
        postService.deletePost(principal, postId);
    }

    public CommunityPostResponse pinPost(OAuth2User principal, Long postId, boolean pinned) {
        return postService.pinPost(principal, postId, pinned);
    }

    public CommunityPostResponse reactToPost(OAuth2User principal, Long postId, String reaction) {
        return reactionService.reactToPost(principal, postId, reaction);
    }

    public void deletePostReaction(OAuth2User principal, Long postId) {
        reactionService.deletePostReaction(principal, postId);
    }

    public CommunityPostResponse bookmarkPost(OAuth2User principal, Long postId) {
        return bookmarkService.bookmark(principal, postId);
    }

    public void deletePostBookmark(OAuth2User principal, Long postId) {
        bookmarkService.deleteBookmark(principal, postId);
    }

    public List<CommunityCommentResponse> comments(OAuth2User principal, Long postId) {
        return commentService.comments(principal, postId);
    }

    public CommunityCommentResponse createComment(
        OAuth2User principal,
        Long postId,
        CreateCommunityCommentRequest request
    ) {
        return commentService.createComment(principal, postId, request);
    }

    public CommunityCommentResponse updateComment(OAuth2User principal, Long commentId, String content) {
        return commentService.updateComment(principal, commentId, content);
    }

    public void deleteComment(OAuth2User principal, Long commentId) {
        commentService.deleteComment(principal, commentId);
    }

    public CommunityCommentResponse reactToComment(OAuth2User principal, Long commentId, String reaction) {
        return reactionService.reactToComment(principal, commentId, reaction);
    }

    public void deleteCommentReaction(OAuth2User principal, Long commentId) {
        reactionService.deleteCommentReaction(principal, commentId);
    }

    public CommunityPostListResponse myPosts(OAuth2User principal, Integer page, Integer size) {
        return myActivityService.authoredPosts(principal, page, size);
    }

    public CommunityCommentListResponse myComments(OAuth2User principal, Integer page, Integer size) {
        return myActivityService.authoredComments(principal, page, size);
    }

    public CommunityPostListResponse myLikedPosts(OAuth2User principal, Integer page, Integer size) {
        return myActivityService.likedPosts(principal, page, size);
    }

    public CommunityCommentListResponse myLikedComments(OAuth2User principal, Integer page, Integer size) {
        return myActivityService.likedComments(principal, page, size);
    }

    public CommunityPostListResponse myBookmarkedPosts(OAuth2User principal, Integer page, Integer size) {
        return myActivityService.bookmarkedPosts(principal, page, size);
    }
}
