package wcwdfu.weasel.user.account.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class UserAccountNicknameTest {

    @Test
    void allowsNicknameChangeOnlyOncePerSevenDays() {
        UserAccount user = user();
        Instant firstChange = Instant.parse("2026-08-01T00:00:00Z");
        user.changeNickname("first", firstChange);

        assertThatThrownBy(() -> user.changeNickname("too-soon", firstChange.plusSeconds(6L * 24L * 60L * 60L)))
            .isInstanceOfSatisfying(NicknameChangeCooldownException.class, exception ->
                assertThat(exception.getAvailableAt()).isEqualTo(Instant.parse("2026-08-08T00:00:00Z"))
            );

        user.changeNickname("second", Instant.parse("2026-08-08T00:00:00Z"));

        assertThat(user.getNickname()).isEqualTo("second");
        assertThat(user.getNicknameChangeAvailableAt()).isEqualTo(Instant.parse("2026-08-15T00:00:00Z"));
    }

    @Test
    void submittingSameNicknameDoesNotConsumeChangeWindow() {
        UserAccount user = user();

        user.changeNickname("nickname", Instant.parse("2026-08-01T00:00:00Z"));

        assertThat(user.getNicknameChangedAt()).isNull();
    }

    @Test
    void normalizesSpacesAndCountsUnicodeCodePoints() {
        UserAccount user = user();

        user.changeNickname("  chart\t master  ", Instant.parse("2026-08-01T00:00:00Z"));

        assertThat(user.getNickname()).isEqualTo("chart master");
        assertThat(NicknamePolicy.fromEmail("😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀@example.com"))
            .isEqualTo("😀".repeat(15));
    }

    private UserAccount user() {
        return new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.parse("2026-08-01T00:00:00Z")
        );
    }
}
