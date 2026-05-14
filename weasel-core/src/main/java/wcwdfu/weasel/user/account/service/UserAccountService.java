package wcwdfu.weasel.user.account.service;

import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;
import wcwdfu.weasel.user.credit.domain.UserCreditWallet;

@Service
public class UserAccountService {

    private final UserAccountRepository userAccountRepository;

    public UserAccountService(UserAccountRepository userAccountRepository) {
        this.userAccountRepository = userAccountRepository;
    }

    @Transactional
    public UserAccount upsertGoogleUser(
        String googleSub,
        String email,
        boolean emailVerified,
        String nickname,
        String name,
        String pictureUrl
    ) {
        Instant now = Instant.now();
        return userAccountRepository.findByGoogleSub(googleSub)
            .map(existing -> {
                existing.updateProfile(email, emailVerified, nickname, name, pictureUrl, now);
                return existing;
            })
            .orElseGet(() -> {
                UserAccount newUser = new UserAccount(
                    googleSub,
                    email,
                    emailVerified,
                    nickname,
                    name,
                    pictureUrl,
                    now
                );
                newUser.attachCreditWallet(UserCreditWallet.createDefault());
                return userAccountRepository.save(newUser);
            });
    }

    @Transactional(readOnly = true)
    public UserAccount getByGoogleSubOrThrow(String googleSub) {
        return userAccountRepository.findByGoogleSub(googleSub)
            .orElseThrow(() -> new IllegalStateException("User not found for google_sub: " + googleSub));
    }
}
