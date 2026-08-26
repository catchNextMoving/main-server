package wcwdfu.weasel.auth;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

@Tag("medium")
@SpringBootTest
@Transactional
class UserNicknameLockIntegrationTest {

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Test
    void locksCaseInsensitiveNicknameNamespaceWithinTransaction() {
        assertThatCode(() -> userAccountRepository.lockNicknameNamespace("Chart Master"))
            .doesNotThrowAnyException();
    }
}
