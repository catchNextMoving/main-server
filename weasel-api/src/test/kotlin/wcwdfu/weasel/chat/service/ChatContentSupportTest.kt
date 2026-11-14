package wcwdfu.weasel.chat.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import tools.jackson.databind.json.JsonMapper
import java.util.function.Consumer

class ChatContentSupportTest {
    private val contentSupport = ChatContentSupport(JsonMapper.builder().build())

    @Test
    fun ignoresNullAndEmptyImageEntriesFromJavaCallers() {
        val empty = org.springframework.mock.web.MockMultipartFile("images", byteArrayOf())
        val image = org.springframework.mock.web.MockMultipartFile("images", byteArrayOf(1))
        val images = listOf(null, empty, image)
        Assertions.assertThat(contentSupport.images(images)).containsExactly(image)
    }

    @Test
    fun normalizesEditableTitle() {
        val title = contentSupport.normalizeEditableTitle("  새   분석\n세션  ")

        Assertions.assertThat(title).isEqualTo("새 분석 세션")
    }

    @Test
    fun rejectsBlankEditableTitle() {
        Assertions.assertThatThrownBy(ThrowingCallable { contentSupport.normalizeEditableTitle("   ") })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(HttpStatus.BAD_REQUEST)
                    Assertions.assertThat(exception.code).isEqualTo("CHAT_INVALID_REQUEST")
                    Assertions.assertThat<String?, Any?>(exception.details).containsEntry("parameter", "title")
                })
    }

    @Test
    fun rejectsEditableTitleLongerThanDatabaseLimit() {
        Assertions.assertThatThrownBy(ThrowingCallable { contentSupport.normalizeEditableTitle("a".repeat(121)) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(HttpStatus.BAD_REQUEST)
                    Assertions.assertThat(exception.code).isEqualTo("CHAT_INVALID_REQUEST")
                    Assertions.assertThat<String?, Any?>(exception.details).containsEntry("maxLength", 120)
                })
    }

    @Test
    fun countsSupplementaryUnicodeCharactersAsOneCharacter() {
        val title: String = "😀".repeat(120)

        Assertions.assertThat(contentSupport.normalizeEditableTitle(title)).isEqualTo(title)
        Assertions.assertThat(contentSupport.normalizeTitle(null, "😀".repeat(121)))
            .isEqualTo("😀".repeat(120))
    }

    @Test
    fun rejectsUnicodeTitleOverCharacterLimit() {
        Assertions.assertThatThrownBy(ThrowingCallable { contentSupport.normalizeEditableTitle("😀".repeat(121)) })
            .isInstanceOf(ChatApiException::class.java)
    }
}
