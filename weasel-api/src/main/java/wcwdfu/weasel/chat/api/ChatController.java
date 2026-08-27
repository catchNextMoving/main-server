package wcwdfu.weasel.chat.api;

import java.util.List;
import java.util.Map;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.chat.api.request.ChatContentJsonRequest;
import wcwdfu.weasel.chat.api.request.UpdateChatThreadTitleRequest;
import wcwdfu.weasel.chat.api.response.ChatMessageListResponse;
import wcwdfu.weasel.chat.api.response.ChatMessageResponse;
import wcwdfu.weasel.chat.api.response.ChatThreadListResponse;
import wcwdfu.weasel.chat.api.response.ChatThreadResponse;
import wcwdfu.weasel.chat.service.ChatService;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;

@RestController
@RequestMapping("/api/v1/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @GetMapping("/threads")
    public ChatThreadListResponse threads(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false) Long beforeLastMessageAt,
        @RequestParam(required = false) Long beforeThreadId,
        @RequestParam(required = false) Integer limit
    ) {
        return chatService.threads(googleSub(principal), beforeLastMessageAt, beforeThreadId, limit);
    }

    @PostMapping(path = "/threads", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ChatThreadResponse createThread(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false) String title,
        @RequestParam(required = false) String content,
        @RequestPart(required = false) ChatContentJsonRequest contentJson,
        @RequestParam(required = false) List<MultipartFile> images
    ) {
        return chatService.createThread(googleSub(principal), title, content, contentJson(contentJson), images);
    }

    @GetMapping("/threads/{threadId}")
    public ChatThreadResponse thread(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long threadId
    ) {
        return chatService.thread(googleSub(principal), threadId);
    }

    @PatchMapping("/threads/{threadId}")
    public ChatThreadResponse updateThreadTitle(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long threadId,
        @RequestBody UpdateChatThreadTitleRequest request
    ) {
        return chatService.updateThreadTitle(googleSub(principal), threadId, request.title());
    }

    @DeleteMapping("/threads/{threadId}")
    public ResponseEntity<Void> deleteThread(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long threadId
    ) {
        chatService.deleteThread(googleSub(principal), threadId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/threads/{threadId}/messages")
    public ChatMessageListResponse messages(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long threadId,
        @RequestParam(required = false) Long beforeMessageId,
        @RequestParam(required = false) Integer limit
    ) {
        return chatService.messages(googleSub(principal), threadId, beforeMessageId, limit);
    }

    @PostMapping(path = "/threads/{threadId}/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ChatMessageResponse createMessage(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long threadId,
        @RequestParam(required = false) String content,
        @RequestPart(required = false) ChatContentJsonRequest contentJson,
        @RequestParam(required = false) List<MultipartFile> images
    ) {
        return chatService.createUserMessage(googleSub(principal), threadId, content, contentJson(contentJson), images);
    }

    @GetMapping("/attachments/{attachmentId}/content")
    public ResponseEntity<Resource> attachmentContent(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long attachmentId,
        @RequestParam(required = false) String variant
    ) {
        StoredChatAttachmentContent content = chatService.attachmentContent(googleSub(principal), attachmentId, variant);
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(content.mimeType()))
            .contentLength(content.fileSizeBytes())
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .body(content.resource());
    }

    private String googleSub(OAuth2User principal) {
        return principal.getAttribute("sub");
    }

    private Map<String, Object> contentJson(ChatContentJsonRequest request) {
        return request == null ? null : request.toMap();
    }
}
