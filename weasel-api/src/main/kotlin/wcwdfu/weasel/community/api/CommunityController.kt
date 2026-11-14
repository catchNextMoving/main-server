package wcwdfu.weasel.community.api

import java.util.UUID
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import wcwdfu.weasel.community.api.request.CommunityPinRequest
import wcwdfu.weasel.community.api.request.CommunityReactionRequest
import wcwdfu.weasel.community.api.request.CreateCommunityCommentRequest
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest
import wcwdfu.weasel.community.api.request.UpdateCommunityCommentRequest
import wcwdfu.weasel.community.api.request.UpdateCommunityPostRequest
import wcwdfu.weasel.community.api.response.CommunityAttachmentUploadResponse
import wcwdfu.weasel.community.api.response.CommunityCommentResponse
import wcwdfu.weasel.community.api.response.CommunityCommentListResponse
import wcwdfu.weasel.community.api.response.CommunityPostListResponse
import wcwdfu.weasel.community.api.response.CommunityPostResponse

import jakarta.validation.Valid
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.community.api.request.*
import wcwdfu.weasel.community.api.response.*
import wcwdfu.weasel.community.service.CommunityActorResolver
import wcwdfu.weasel.community.service.CommunityAttachmentService
import wcwdfu.weasel.community.service.CommunityService
import java.util.*

@RestController
@RequestMapping("/api/v1/community")
class CommunityController(
    private val communityService: CommunityService,
    private val attachmentService: CommunityAttachmentService,
    private val actorResolver: CommunityActorResolver
) {
    @GetMapping("/posts")
    fun posts(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(defaultValue = "free") category: String?,
        @RequestParam(defaultValue = "1") page: Int?,
        @RequestParam(required = false) size: Int?
    ): CommunityPostListResponse? { return communityService.posts(principal, category, page, size) }

    @GetMapping("/posts/{postId}")
    fun post(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?
    ): CommunityPostResponse? { return communityService.post(principal, postId) }

    @GetMapping("/posts/{postId}/edit")
    fun postForEdit(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?
    ): CommunityPostResponse? { return communityService.postForEdit(principal, postId) }

    @PostMapping("/posts")
    fun createPost(
        @AuthenticationPrincipal principal: OAuth2User?,
        @Valid @RequestBody request: @Valid CreateCommunityPostRequest
    ): ResponseEntity<CommunityPostResponse> {
        return ResponseEntity.status(201).body<CommunityPostResponse>(communityService.createPost(principal, request))
    }

    @PatchMapping("/posts/{postId}")
    fun updatePost(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?,
        @Valid @RequestBody request: @Valid UpdateCommunityPostRequest
    ): CommunityPostResponse? { return communityService.updatePost(principal, postId, request) }

    @DeleteMapping("/posts/{postId}")
    fun deletePost(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?
    ): ResponseEntity<Void> {
        communityService.deletePost(principal, postId)
        return ResponseEntity.noContent().build<Void>()
    }

    @PatchMapping("/posts/{postId}/pin")
    fun pinPost(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?,
        @Valid @RequestBody request: @Valid CommunityPinRequest
    ): CommunityPostResponse? { return communityService.pinPost(principal, postId, request.isPinned!!) }

    @PutMapping("/posts/{postId}/reaction")
    fun reactToPost(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?,
        @Valid @RequestBody request: @Valid CommunityReactionRequest
    ): CommunityPostResponse? { return communityService.reactToPost(principal, postId, request.reaction) }

    @DeleteMapping("/posts/{postId}/reaction")
    fun deletePostReaction(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?
    ): ResponseEntity<Void> {
        communityService.deletePostReaction(principal, postId)
        return ResponseEntity.noContent().build<Void>()
    }

    @PutMapping("/posts/{postId}/bookmark")
    fun bookmarkPost(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?
    ): CommunityPostResponse? { return communityService.bookmarkPost(principal, postId) }

    @DeleteMapping("/posts/{postId}/bookmark")
    fun deletePostBookmark(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?
    ): ResponseEntity<Void> {
        communityService.deletePostBookmark(principal, postId)
        return ResponseEntity.noContent().build<Void>()
    }

    @GetMapping("/posts/{postId}/comments")
    fun comments(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?
    ): MutableList<CommunityCommentResponse>? { return communityService.comments(principal, postId) }

    @PostMapping("/posts/{postId}/comments")
    fun createComment(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable postId: Long?,
        @Valid @RequestBody request: @Valid CreateCommunityCommentRequest
    ): ResponseEntity<CommunityCommentResponse> {
        return ResponseEntity.status(201)
            .body<CommunityCommentResponse>(communityService.createComment(principal, postId, request))
    }

    @PatchMapping("/comments/{commentId}")
    fun updateComment(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable commentId: Long?,
        @Valid @RequestBody request: @Valid UpdateCommunityCommentRequest
    ): CommunityCommentResponse? { return communityService.updateComment(principal, commentId, request.content) }

    @DeleteMapping("/comments/{commentId}")
    fun deleteComment(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable commentId: Long?
    ): ResponseEntity<Void> {
        communityService.deleteComment(principal, commentId)
        return ResponseEntity.noContent().build<Void>()
    }

    @PutMapping("/comments/{commentId}/reaction")
    fun reactToComment(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable commentId: Long?,
        @Valid @RequestBody request: @Valid CommunityReactionRequest
    ): CommunityCommentResponse? { return communityService.reactToComment(principal, commentId, request.reaction) }

    @DeleteMapping("/comments/{commentId}/reaction")
    fun deleteCommentReaction(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable commentId: Long?
    ): ResponseEntity<Void> {
        communityService.deleteCommentReaction(principal, commentId)
        return ResponseEntity.noContent().build<Void>()
    }

    @GetMapping("/me/posts")
    fun myPosts(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(defaultValue = "1") page: Int?,
        @RequestParam(required = false) size: Int?
    ): CommunityPostListResponse? { return communityService.myPosts(principal, page, size) }

    @GetMapping("/me/comments")
    fun myComments(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(defaultValue = "1") page: Int?,
        @RequestParam(required = false) size: Int?
    ): CommunityCommentListResponse? { return communityService.myComments(principal, page, size) }

    @GetMapping("/me/liked-posts")
    fun myLikedPosts(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(defaultValue = "1") page: Int?,
        @RequestParam(required = false) size: Int?
    ): CommunityPostListResponse? { return communityService.myLikedPosts(principal, page, size) }

    @GetMapping("/me/liked-comments")
    fun myLikedComments(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(defaultValue = "1") page: Int?,
        @RequestParam(required = false) size: Int?
    ): CommunityCommentListResponse? { return communityService.myLikedComments(principal, page, size) }

    @GetMapping("/me/bookmarked-posts")
    fun myBookmarkedPosts(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(defaultValue = "1") page: Int?,
        @RequestParam(required = false) size: Int?
    ): CommunityPostListResponse? { return communityService.myBookmarkedPosts(principal, page, size) }

    @PostMapping(path = ["/attachments/images"], consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun uploadImage(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestPart("file") file: MultipartFile
    ): ResponseEntity<CommunityAttachmentUploadResponse> {
        val actor = actorResolver.require(principal)
        return ResponseEntity.status(201)
            .body<CommunityAttachmentUploadResponse>(attachmentService.upload(actor, file))
    }

    @DeleteMapping("/attachments/images/{attachmentId}")
    fun deleteImage(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable attachmentId: UUID?
    ): ResponseEntity<Void> {
        attachmentService.deleteUnused(actorResolver.require(principal), attachmentId)
        return ResponseEntity.noContent().build<Void>()
    }

    @GetMapping("/attachments/images/{attachmentId}/content")
    fun imageContent(@PathVariable attachmentId: UUID?): ResponseEntity<Resource> {
        val content = attachmentService.content(attachmentId)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(content!!.contentType!!))
            .contentLength(content.fileSizeBytes)
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .body<Resource>(content.resource)
    }
}
