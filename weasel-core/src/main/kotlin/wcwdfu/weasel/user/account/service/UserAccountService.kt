package wcwdfu.weasel.user.account.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.user.account.domain.DuplicateNicknameException
import wcwdfu.weasel.user.account.domain.NicknamePolicy
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import wcwdfu.weasel.user.credit.domain.UserCreditWallet
import java.time.Instant
import java.util.function.Function
import java.util.function.Supplier

@Service
class UserAccountService(private val userAccountRepository: UserAccountRepository) {
    @Transactional
    fun upsertGoogleUser(
        googleSub: String?,
        email: String?,
        emailVerified: Boolean,
        name: String?,
        pictureUrl: String?
    ): UserAccount {
        val now = Instant.now()
        return userAccountRepository.findByGoogleSub(googleSub)
            .map<UserAccount>(Function { existing: UserAccount ->
                existing.updateGoogleProfile(email, emailVerified, name, pictureUrl, now)
                existing
            })
            .orElseGet(Supplier {
                val newUser = UserAccount(
                    googleSub,
                    email,
                    emailVerified,
                    uniqueDefaultNickname(email),
                    name,
                    pictureUrl,
                    now
                )
                newUser.attachCreditWallet(UserCreditWallet.Companion.createDefault())
                userAccountRepository.save<UserAccount>(newUser)
            })
    }

    @Transactional(readOnly = true)
    fun getByGoogleSubOrThrow(googleSub: String?): UserAccount {
        return userAccountRepository.findByGoogleSub(googleSub)
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("User not found for google_sub: " + googleSub) })
    }

    @Transactional
    fun getByGoogleSubForUpdateOrThrow(googleSub: String?): UserAccount {
        return userAccountRepository.findByGoogleSubForUpdate(googleSub)
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("User not found for google_sub: " + googleSub) })
    }

    @Transactional
    fun changeNickname(user: UserAccount, nickname: String?, changedAt: Instant) {
        val normalizedNickname = NicknamePolicy.normalizeAndValidate(nickname)
        if (user.getNickname() == normalizedNickname) return
        userAccountRepository.lockNicknameNamespace(normalizedNickname)
        if (userAccountRepository.existsByNicknameIgnoreCaseAndIdNot(normalizedNickname, user.id)) {
            throw DuplicateNicknameException()
        }
        user.changeNickname(normalizedNickname, changedAt)
        userAccountRepository.flush()
    }

    private fun uniqueDefaultNickname(email: String?): String {
        val baseNickname = NicknamePolicy.fromEmail(email)
        userAccountRepository.lockNicknameNamespace(baseNickname)
        if (!userAccountRepository.existsByNicknameIgnoreCase(baseNickname)) return baseNickname
        for (suffix in 2..<Long.MAX_VALUE) {
            val candidate = NicknamePolicy.withSuffix(baseNickname, suffix)
            userAccountRepository.lockNicknameNamespace(candidate)
            if (!userAccountRepository.existsByNicknameIgnoreCase(candidate)) return candidate
        }
        throw IllegalStateException("A unique default nickname could not be generated.")
    }
}
