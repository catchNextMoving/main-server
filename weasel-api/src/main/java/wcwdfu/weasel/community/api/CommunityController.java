package wcwdfu.weasel.community.api;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.community.api.request.CommunityPinRequest;
import wcwdfu.weasel.community.api.request.CommunityReactionRequest;
import wcwdfu.weasel.community.api.request.CreateCommunityCommentRequest;
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest;
import wcwdfu.weasel.community.api.request.UpdateCommunityCommentRequest;
import wcwdfu.weasel.community.api.request.UpdateCommunityPostRequest;
import wcwdfu.weasel.community.api.response.CommunityAttachmentUploadResponse;
import wcwdfu.weasel.community.api.response.CommunityCommentResponse;
import wcwdfu.weasel.community.api.response.CommunityCommentListResponse;
import wcwdfu.weasel.community.api.response.CommunityPostListResponse;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.service.CommunityActor;
import wcwdfu.weasel.community.service.CommunityActorResolver;
import wcwdfu.weasel.community.service.CommunityAttachmentService;
import wcwdfu.weasel.community.service.CommunityService;
import wcwdfu.weasel.community.storage.StoredCommunityImageContent;

@RestController
@RequestMapping("/api/v1/community")
public class CommunityController {
    private final CommunityService communityService;
    private final CommunityAttachmentService attachmentService;
    private final CommunityActorResolver actorResolver;

    public CommunityController(
        CommunityService communityService,
        CommunityAttachmentService attachmentService,
        CommunityActorResolver actorResolver
    ) {
        this.communityService = communityService;
        this.attachmentService = attachmentService;
        this.actorResolver = actorResolver;
    }

    @GetMapping("/posts")
    public CommunityPostListResponse posts(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "free") String category,
        @RequestParam(defaultValue = "1") Integer page,
        @RequestParam(required = false) Integer size
    ) {
        return communityService.posts(principal, category, page, size);
    }

    @GetMapping("/posts/{postId}")
    public CommunityPostResponse post(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId
    ) {
        return communityService.post(principal, postId);
    }

    @GetMapping("/posts/{postId}/edit")
    public CommunityPostResponse postForEdit(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId
    ) {
        return communityService.postForEdit(principal, postId);
    }

    @PostMapping("/posts")
    public ResponseEntity<CommunityPostResponse> createPost(
        @AuthenticationPrincipal OAuth2User principal,
        @Valid @RequestBody CreateCommunityPostRequest request
    ) {
        return ResponseEntity.status(201).body(communityService.createPost(principal, request));
    }

    @PatchMapping("/posts/{postId}")
    public CommunityPostResponse updatePost(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId,
        @Valid @RequestBody UpdateCommunityPostRequest request
    ) {
        return communityService.updatePost(principal, postId, request);
    }

    @DeleteMapping("/posts/{postId}")
    public ResponseEntity<Void> deletePost(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId
    ) {
        communityService.deletePost(principal, postId);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/posts/{postId}/pin")
    public CommunityPostResponse pinPost(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId,
        @Valid @RequestBody CommunityPinRequest request
    ) {
        return communityService.pinPost(principal, postId, request.isPinned());
    }

    @PutMapping("/posts/{postId}/reaction")
    public CommunityPostResponse reactToPost(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId,
        @Valid @RequestBody CommunityReactionRequest request
    ) {
        return communityService.reactToPost(principal, postId, request.reaction());
    }

    @DeleteMapping("/posts/{postId}/reaction")
    public ResponseEntity<Void> deletePostReaction(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId
    ) {
        communityService.deletePostReaction(principal, postId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/posts/{postId}/bookmark")
    public CommunityPostResponse bookmarkPost(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId
    ) {
        return communityService.bookmarkPost(principal, postId);
    }

    @DeleteMapping("/posts/{postId}/bookmark")
    public ResponseEntity<Void> deletePostBookmark(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId
    ) {
        communityService.deletePostBookmark(principal, postId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/posts/{postId}/comments")
    public List<CommunityCommentResponse> comments(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId
    ) {
        return communityService.comments(principal, postId);
    }

    @PostMapping("/posts/{postId}/comments")
    public ResponseEntity<CommunityCommentResponse> createComment(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long postId,
        @Valid @RequestBody CreateCommunityCommentRequest request
    ) {
        return ResponseEntity.status(201).body(communityService.createComment(principal, postId, request));
    }

    @PatchMapping("/comments/{commentId}")
    public CommunityCommentResponse updateComment(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long commentId,
        @Valid @RequestBody UpdateCommunityCommentRequest request
    ) {
        return communityService.updateComment(principal, commentId, request.content());
    }

    @DeleteMapping("/comments/{commentId}")
    public ResponseEntity<Void> deleteComment(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long commentId
    ) {
        communityService.deleteComment(principal, commentId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/comments/{commentId}/reaction")
    public CommunityCommentResponse reactToComment(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long commentId,
        @Valid @RequestBody CommunityReactionRequest request
    ) {
        return communityService.reactToComment(principal, commentId, request.reaction());
    }

    @DeleteMapping("/comments/{commentId}/reaction")
    public ResponseEntity<Void> deleteCommentReaction(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long commentId
    ) {
        communityService.deleteCommentReaction(principal, commentId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me/posts")
    public CommunityPostListResponse myPosts(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "1") Integer page,
        @RequestParam(required = false) Integer size
    ) {
        return communityService.myPosts(principal, page, size);
    }

    @GetMapping("/me/comments")
    public CommunityCommentListResponse myComments(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "1") Integer page,
        @RequestParam(required = false) Integer size
    ) {
        return communityService.myComments(principal, page, size);
    }

    @GetMapping("/me/liked-posts")
    public CommunityPostListResponse myLikedPosts(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "1") Integer page,
        @RequestParam(required = false) Integer size
    ) {
        return communityService.myLikedPosts(principal, page, size);
    }

    @GetMapping("/me/liked-comments")
    public CommunityCommentListResponse myLikedComments(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "1") Integer page,
        @RequestParam(required = false) Integer size
    ) {
        return communityService.myLikedComments(principal, page, size);
    }

    @GetMapping("/me/bookmarked-posts")
    public CommunityPostListResponse myBookmarkedPosts(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "1") Integer page,
        @RequestParam(required = false) Integer size
    ) {
        return communityService.myBookmarkedPosts(principal, page, size);
    }

    @PostMapping(path = "/attachments/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CommunityAttachmentUploadResponse> uploadImage(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestPart("file") MultipartFile file
    ) {
        CommunityActor actor = actorResolver.require(principal);
        return ResponseEntity.status(201).body(attachmentService.upload(actor, file));
    }

    @DeleteMapping("/attachments/images/{attachmentId}")
    public ResponseEntity<Void> deleteImage(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable UUID attachmentId
    ) {
        attachmentService.deleteUnused(actorResolver.require(principal), attachmentId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/attachments/images/{attachmentId}/content")
    public ResponseEntity<Resource> imageContent(@PathVariable UUID attachmentId) {
        StoredCommunityImageContent content = attachmentService.content(attachmentId);
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(content.contentType()))
            .contentLength(content.fileSizeBytes())
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .body(content.resource());
    }
}
