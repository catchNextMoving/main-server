package wcwdfu.weasel.community.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import wcwdfu.weasel.community.service.CommunityApiException;

class LocalCommunityAttachmentStorageTest {
    @TempDir Path tempDir;

    @Test
    void storesWebpOnlyWhenSignatureMatches() {
        byte[] webp = new byte[] {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8'};
        LocalCommunityAttachmentStorage storage = new LocalCommunityAttachmentStorage(tempDir.toString(), 1024);

        StoredCommunityImage stored = storage.storeImage(
            7L,
            new MockMultipartFile("file", "chart.webp", "image/webp", webp)
        );

        assertThat(stored.contentType()).isEqualTo("image/webp");
        assertThat(stored.storageKey()).startsWith("community-attachments/");
        assertThat(Files.isRegularFile(tempDir.resolve(stored.storageKey()))).isTrue();
        assertThat(storage.load("LOCAL", stored.storageKey(), stored.contentType(), stored.fileSizeBytes()).resource().exists())
            .isTrue();
    }

    @Test
    void rejectsSpoofedContentType() {
        LocalCommunityAttachmentStorage storage = new LocalCommunityAttachmentStorage(tempDir.toString(), 1024);

        assertThatThrownBy(() -> storage.storeImage(
            7L,
            new MockMultipartFile("file", "fake.png", "image/png", "not-an-image".getBytes())
        )).isInstanceOf(CommunityApiException.class)
            .extracting("status.value")
            .isEqualTo(415);
    }

    @Test
    void rejectsOversizedFile() {
        LocalCommunityAttachmentStorage storage = new LocalCommunityAttachmentStorage(tempDir.toString(), 4);

        assertThatThrownBy(() -> storage.storeImage(
            7L,
            new MockMultipartFile("file", "large.jpg", "image/jpeg", new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1, 2})
        )).isInstanceOf(CommunityApiException.class)
            .extracting("status.value")
            .isEqualTo(413);
    }
}
