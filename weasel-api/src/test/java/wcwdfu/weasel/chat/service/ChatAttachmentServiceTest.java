package wcwdfu.weasel.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.infra.ChatAttachmentRepository;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;

class ChatAttachmentServiceTest {

    @ParameterizedTest
    @ValueSource(strings = {"display", "preview"})
    void rejectedImagesCannotBeReadEvenBeforePhysicalDeletion(String variant) {
        ChatAttachmentRepository repository = mock(ChatAttachmentRepository.class);
        ChatAttachmentStorage storage = mock(ChatAttachmentStorage.class);
        ChatAttachmentService service = new ChatAttachmentService(repository, storage);
        ChatAttachment attachment = new ChatAttachment(
            null, ChatAttachmentType.IMAGE, "LOCAL", "display.jpg", "upload.png",
            "image/jpeg", 100L, 10, 10, null, Map.of()
        );
        attachment.requireImageReplacement();
        when(repository.findByIdAndMessageThreadUserAccountId(30L, 1L)).thenReturn(Optional.of(attachment));

        assertThatThrownBy(() -> service.content(1L, 30L, variant))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                assertThat(exception.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                assertThat(exception.getCode()).isEqualTo("CHAT_ATTACHMENT_NOT_FOUND");
            });
        verifyNoInteractions(storage);
    }
}
