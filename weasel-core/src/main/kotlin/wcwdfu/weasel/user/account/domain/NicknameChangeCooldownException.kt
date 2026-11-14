package wcwdfu.weasel.user.account.domain

import java.time.Instant

class NicknameChangeCooldownException(val availableAt: Instant?) :
    RuntimeException("Nickname can be changed after " + availableAt + ".")
