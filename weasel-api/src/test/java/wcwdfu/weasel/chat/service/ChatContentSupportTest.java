package wcwdfu.weasel.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

class ChatContentSupportTest {

    private final ChatContentSupport contentSupport = new ChatContentSupport(JsonMapper.builder().build());

    @Test
    void normalizesEditableTitle() {
        String title = contentSupport.normalizeEditableTitle("  새   분석\n세션  ");

        assertThat(title).isEqualTo("새 분석 세션");
    }

    @Test
    void rejectsBlankEditableTitle() {
        assertThatThrownBy(() -> contentSupport.normalizeEditableTitle("   "))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(exception.getCode()).isEqualTo("CHAT_INVALID_REQUEST");
                assertThat(exception.getDetails()).containsEntry("parameter", "title");
            });
    }

    @Test
    void rejectsEditableTitleLongerThanDatabaseLimit() {
        assertThatThrownBy(() -> contentSupport.normalizeEditableTitle("a".repeat(121)))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(exception.getCode()).isEqualTo("CHAT_INVALID_REQUEST");
                assertThat(exception.getDetails()).containsEntry("maxLength", 120);
            });
    }

    @Test
    void countsSupplementaryUnicodeCharactersAsOneCharacter() {
        String title = "😀".repeat(120);

        assertThat(contentSupport.normalizeEditableTitle(title)).isEqualTo(title);
        assertThat(contentSupport.normalizeTitle(null, "😀".repeat(121)))
            .isEqualTo("😀".repeat(120));
    }

    @Test
    void rejectsUnicodeTitleOverCharacterLimit() {
        assertThatThrownBy(() -> contentSupport.normalizeEditableTitle("😀".repeat(121)))
            .isInstanceOf(ChatApiException.class);
    }
}
