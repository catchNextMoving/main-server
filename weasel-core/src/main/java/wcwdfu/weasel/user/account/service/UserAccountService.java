package wcwdfu.weasel.user.account.service;

import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.user.account.domain.DuplicateNicknameException;
import wcwdfu.weasel.user.account.domain.NicknamePolicy;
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
        String name,
        String pictureUrl
    ) {
        Instant now = Instant.now();
        return userAccountRepository.findByGoogleSub(googleSub)
            .map(existing -> {
                existing.updateGoogleProfile(email, emailVerified, name, pictureUrl, now);
                return existing;
            })
            .orElseGet(() -> {
                UserAccount newUser = new UserAccount(
                    googleSub,
                    email,
                    emailVerified,
                    uniqueDefaultNickname(email),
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

    @Transactional
    public UserAccount getByGoogleSubForUpdateOrThrow(String googleSub) {
        return userAccountRepository.findByGoogleSubForUpdate(googleSub)
            .orElseThrow(() -> new IllegalStateException("User not found for google_sub: " + googleSub));
    }

    @Transactional
    public void changeNickname(UserAccount user, String nickname, Instant changedAt) {
        String normalizedNickname = NicknamePolicy.normalizeAndValidate(nickname);
        if (user.getNickname().equals(normalizedNickname)) return;
        userAccountRepository.lockNicknameNamespace(normalizedNickname);
        if (userAccountRepository.existsByNicknameIgnoreCaseAndIdNot(normalizedNickname, user.getId())) {
            throw new DuplicateNicknameException();
        }
        user.changeNickname(normalizedNickname, changedAt);
        userAccountRepository.flush();
    }

    private String uniqueDefaultNickname(String email) {
        String baseNickname = NicknamePolicy.fromEmail(email);
        userAccountRepository.lockNicknameNamespace(baseNickname);
        if (!userAccountRepository.existsByNicknameIgnoreCase(baseNickname)) return baseNickname;
        for (long suffix = 2; suffix < Long.MAX_VALUE; suffix++) {
            String candidate = NicknamePolicy.withSuffix(baseNickname, suffix);
            userAccountRepository.lockNicknameNamespace(candidate);
            if (!userAccountRepository.existsByNicknameIgnoreCase(candidate)) return candidate;
        }
        throw new IllegalStateException("A unique default nickname could not be generated.");
    }

}
