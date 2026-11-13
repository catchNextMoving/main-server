package wcwdfu.weasel.user.account.domain

class InvalidNicknameException(val reason: String?, message: String?) : IllegalArgumentException(message)
