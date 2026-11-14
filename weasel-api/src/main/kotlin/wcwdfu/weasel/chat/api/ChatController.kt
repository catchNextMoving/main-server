package wcwdfu.weasel.chat.api

import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController

import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.chat.api.request.ChatContentJsonRequest
import wcwdfu.weasel.chat.api.request.UpdateChatThreadTitleRequest
import wcwdfu.weasel.chat.api.response.ChatMessageListResponse
import wcwdfu.weasel.chat.api.response.ChatMessageResponse
import wcwdfu.weasel.chat.api.response.ChatThreadListResponse
import wcwdfu.weasel.chat.api.response.ChatThreadResponse
import wcwdfu.weasel.chat.service.ChatService

@RestController
@RequestMapping("/api/v1/chat")
class ChatController(private val chatService: ChatService) {
    @GetMapping("/threads")
    fun threads(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestParam(required = false) beforeLastMessageAt: Long?,
        @RequestParam(required = false) beforeThreadId: Long?,
        @RequestParam(required = false) limit: Int?
    ): ChatThreadListResponse? {
        return chatService.threads(googleSub(principal), beforeLastMessageAt, beforeThreadId, limit)
    }

    @PostMapping(path = ["/threads"], consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun createThread(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestParam(required = false) title: String?,
        @RequestParam(required = false) content: String?,
        @RequestPart(required = false) contentJson: ChatContentJsonRequest?,
        @RequestParam(required = false) images: MutableList<MultipartFile>?
    ): ChatThreadResponse? {
        return chatService.createThread(googleSub(principal), title, content, contentJson(contentJson), images)
    }

    @GetMapping("/threads/{threadId}")
    fun thread(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable threadId: Long?
    ): ChatThreadResponse? { return chatService.thread(googleSub(principal), threadId!!) }

    @PatchMapping("/threads/{threadId}")
    fun updateThreadTitle(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable threadId: Long?,
        @RequestBody request: UpdateChatThreadTitleRequest
    ): ChatThreadResponse? { return chatService.updateThreadTitle(googleSub(principal), threadId!!, request.title) }

    @DeleteMapping("/threads/{threadId}")
    fun deleteThread(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable threadId: Long?
    ): ResponseEntity<Void> {
        chatService.deleteThread(googleSub(principal), threadId!!)
        return ResponseEntity.noContent().build<Void>()
    }

    @GetMapping("/threads/{threadId}/messages")
    fun messages(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable threadId: Long?,
        @RequestParam(required = false) beforeMessageId: Long?,
        @RequestParam(required = false) limit: Int?
    ): ChatMessageListResponse? {
        return chatService.messages(googleSub(principal), threadId!!, beforeMessageId, limit)
    }

    @PostMapping(path = ["/threads/{threadId}/messages"], consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun createMessage(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable threadId: Long?,
        @RequestParam(required = false) content: String?,
        @RequestPart(required = false) contentJson: ChatContentJsonRequest?,
        @RequestParam(required = false) images: MutableList<MultipartFile>?
    ): ChatMessageResponse? {
        return chatService.createUserMessage(googleSub(principal), threadId!!, content, contentJson(contentJson), images)
    }

    @GetMapping("/attachments/{attachmentId}/content")
    fun attachmentContent(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable attachmentId: Long?,
        @RequestParam(required = false) variant: String?
    ): ResponseEntity<Resource> {
        val content = chatService.attachmentContent(googleSub(principal), attachmentId, variant)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(content!!.mimeType!!))
            .contentLength(content.fileSizeBytes)
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .body<Resource>(content.resource)
    }

    private fun googleSub(principal: OAuth2User): String? { return principal.getAttribute<String>("sub") }

    private fun contentJson(request: ChatContentJsonRequest?): MutableMap<String, Any?>? {
        return if (request == null) null else request.toMap()
    }
}
