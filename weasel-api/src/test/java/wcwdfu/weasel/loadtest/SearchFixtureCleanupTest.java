package wcwdfu.weasel.loadtest;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SearchFixtureCleanupTest {
    @TempDir Path root;
    private static final String KEY = "chat-attachments/2026/09/42/11111111-1111-1111-1111-111111111111/display.jpg";

    @Test
    void acceptsOnlyMissingFilesWithTheExactFixtureOwner() throws Exception {
        SearchFixtureCleanup.requireAbsent(root, 42, "LOCAL", KEY);
        assertThatThrownBy(() -> SearchFixtureCleanup.requireAbsent(root, 43, "LOCAL", KEY))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SearchFixtureCleanup.requireAbsent(root, 42, "S3", KEY))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SearchFixtureCleanup.requireAbsent(root, 42, "LOCAL", "../" + KEY))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refusesExistingFilesWithoutDeletingThem() throws Exception {
        Path file = root.resolve(KEY);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "fixture");
        assertThatThrownBy(() -> SearchFixtureCleanup.requireAbsent(root, 42, "LOCAL", KEY))
            .isInstanceOf(IllegalStateException.class);
        org.assertj.core.api.Assertions.assertThat(Files.readString(file)).isEqualTo("fixture");
    }
}
