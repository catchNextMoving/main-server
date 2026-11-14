package wcwdfu.weasel.auth

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.user.account.infra.UserAccountRepository

@Tag("medium")
@SpringBootTest
@Transactional
class UserNicknameLockIntegrationTest {
    @Autowired
    private lateinit var userAccountRepository: UserAccountRepository

    @Test
    fun locksCaseInsensitiveNicknameNamespaceWithinTransaction() {
        Assertions.assertThatCode(ThrowingCallable { userAccountRepository.lockNicknameNamespace("Chart Master") })
            .doesNotThrowAnyException()
    }
}
