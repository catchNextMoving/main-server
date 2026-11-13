package wcwdfu.weasel.user.account.domain

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.function.Consumer

class UserAccountNicknameTest {
    @Test
    fun allowsNicknameChangeOnlyOncePerSevenDays() {
        val user = user()
        val firstChange = Instant.parse("2026-08-01T00:00:00Z")
        user.changeNickname("first", firstChange)

        Assertions.assertThatThrownBy(ThrowingCallable {
            user.changeNickname(
                "too-soon",
                firstChange.plusSeconds(6L * 24L * 60L * 60L)
            )
        })
            .isInstanceOfSatisfying<NicknameChangeCooldownException?>(
                NicknameChangeCooldownException::class.java,
                Consumer { exception: NicknameChangeCooldownException ->
                    Assertions.assertThat(exception.availableAt).isEqualTo(Instant.parse("2026-08-08T00:00:00Z"))
                }
            )

        user.changeNickname("second", Instant.parse("2026-08-08T00:00:00Z"))

        Assertions.assertThat(user.getNickname()).isEqualTo("second")
        Assertions.assertThat(user.nicknameChangeAvailableAt).isEqualTo(Instant.parse("2026-08-15T00:00:00Z"))
    }

    @Test
    fun submittingSameNicknameDoesNotConsumeChangeWindow() {
        val user = user()

        user.changeNickname("nickname", Instant.parse("2026-08-01T00:00:00Z"))

        Assertions.assertThat(user.nicknameChangedAt).isNull()
    }

    @Test
    fun normalizesSpacesAndCountsUnicodeCodePoints() {
        val user = user()

        user.changeNickname("  chart\t master  ", Instant.parse("2026-08-01T00:00:00Z"))

        Assertions.assertThat(user.getNickname()).isEqualTo("chart master")
        Assertions.assertThat(NicknamePolicy.fromEmail("😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀@example.com"))
            .isEqualTo("😀".repeat(15))
    }

    private fun user(): UserAccount {
        return UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.parse("2026-08-01T00:00:00Z")
        )
    }
}
