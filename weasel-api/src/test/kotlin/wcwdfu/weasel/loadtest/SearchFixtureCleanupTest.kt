package wcwdfu.weasel.loadtest

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SearchFixtureCleanupTest {
    @TempDir
    lateinit var root: Path

    @Test
    @kotlin.Throws(Exception::class)
    fun acceptsOnlyMissingFilesWithTheExactFixtureOwner() {
        SearchFixtureCleanup.requireAbsent(root, 42, "LOCAL", KEY)
        Assertions.assertThatThrownBy(ThrowingCallable { SearchFixtureCleanup.requireAbsent(root, 43, "LOCAL", KEY) })
            .isInstanceOf(IllegalStateException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable { SearchFixtureCleanup.requireAbsent(root, 42, "S3", KEY) })
            .isInstanceOf(IllegalStateException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable {
            SearchFixtureCleanup.requireAbsent(
                root,
                42,
                "LOCAL",
                "../" + KEY
            )
        })
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun refusesExistingFilesWithoutDeletingThem() {
        val file: Path = root.resolve(KEY)
        Files.createDirectories(file.getParent())
        Files.writeString(file, "fixture")
        Assertions.assertThatThrownBy(ThrowingCallable { SearchFixtureCleanup.requireAbsent(root, 42, "LOCAL", KEY) })
            .isInstanceOf(IllegalStateException::class.java)
        Assertions.assertThat(Files.readString(file)).isEqualTo("fixture")
    }

    companion object {
        private const val KEY = "chat-attachments/2026/09/42/11111111-1111-1111-1111-111111111111/display.jpg"
    }
}
