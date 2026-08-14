package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityPostAttachment;
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository;
import wcwdfu.weasel.community.storage.CommunityAttachmentStorage;
import wcwdfu.weasel.user.account.domain.UserAccount;

class CommunityAttachmentServiceTest {
    private static final long TEN_MEGABYTES = 10L * 1024L * 1024L;

    private final CommunityPostAttachmentRepository attachmentRepository =
        mock(CommunityPostAttachmentRepository.class);
    private final CommunityAttachmentStorage storage = mock(CommunityAttachmentStorage.class);
    private final CommunityAttachmentDeletionService deletionService = mock(CommunityAttachmentDeletionService.class);
    private CommunityAttachmentService service;
    private UserAccount user;
    private CommunityActor actor;
    private CommunityPost post;

    @BeforeEach
    void setUp() {
        user = user(1L);
        actor = new CommunityActor(user);
        post = new CommunityPost(
            CommunityCategory.FREE, user, "title",
            new ObjectMapper().createObjectNode().put("type", "doc"), "content", 1
        );
        ReflectionTestUtils.setField(post, "id", 10L);
        service = new CommunityAttachmentService(
            attachmentRepository,
            storage,
            new CommunityAuthorizationPolicy(),
            deletionService,
            TEN_MEGABYTES,
            500
        );
    }

    @Test
    void attachmentsWhoseCombinedSizeIsExactlyTenMegabytesAreAccepted() {
        CommunityPostAttachment first = attachment(5L * 1024L * 1024L);
        CommunityPostAttachment second = attachment(5L * 1024L * 1024L);
        when(attachmentRepository.findLockedWithRelationsById(first.getId())).thenReturn(Optional.of(first));
        when(attachmentRepository.findLockedWithRelationsById(second.getId())).thenReturn(Optional.of(second));

        service.attachToPost(post, actor, List.of(first.getId(), second.getId()));

        assertThat(first.getPost()).isSameAs(post);
        assertThat(first.getSortOrder()).isZero();
        assertThat(second.getPost()).isSameAs(post);
        assertThat(second.getSortOrder()).isEqualTo(1);
    }

    @Test
    void attachmentsOverTenMegabytesAreRejectedBeforeAnyAttachmentIsLinked() {
        CommunityPostAttachment first = attachment(6L * 1024L * 1024L);
        CommunityPostAttachment second = attachment(5L * 1024L * 1024L);
        when(attachmentRepository.findLockedWithRelationsById(first.getId())).thenReturn(Optional.of(first));
        when(attachmentRepository.findLockedWithRelationsById(second.getId())).thenReturn(Optional.of(second));

        assertThatThrownBy(() -> service.attachToPost(post, actor, List.of(first.getId(), second.getId())))
            .isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_ATTACHMENT_TOTAL_SIZE_EXCEEDED");
        assertThat(first.getPost()).isNull();
        assertThat(second.getPost()).isNull();
    }

    @Test
    void moreThanFiveAttachmentsAreRejected() {
        List<UUID> attachmentIds = List.of(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID()
        );

        assertThatThrownBy(() -> service.attachToPost(post, actor, attachmentIds))
            .isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_ATTACHMENT_COUNT_EXCEEDED");
    }

    @Test
    void imageRemovedWhileEditingPostIsQueuedForReliableDeletion() {
        CommunityPostAttachment attachment = attachment(1024L);
        attachment.attachTo(post, 0);
        when(attachmentRepository.findAllByPostIdOrderBySortOrderAsc(post.getId()))
            .thenReturn(List.of(attachment));

        service.replacePostAttachments(post, actor, List.of());

        verify(attachmentRepository).delete(attachment);
        verify(deletionService).enqueue(attachment.getStorageProvider(), attachment.getStorageKey());
    }

    private CommunityPostAttachment attachment(long fileSizeBytes) {
        UUID id = UUID.randomUUID();
        return new CommunityPostAttachment(
            id,
            user,
            "LOCAL",
            "community-attachments/2026/08/1/" + id + ".png",
            "chart.png",
            "image/png",
            fileSizeBytes
        );
    }

    private UserAccount user(Long id) {
        UserAccount account = new UserAccount(
            "sub-" + id,
            id + "@example.com",
            true,
            "user-" + id,
            "User",
            null,
            Instant.now()
        );
        ReflectionTestUtils.setField(account, "id", id);
        return account;
    }
}
