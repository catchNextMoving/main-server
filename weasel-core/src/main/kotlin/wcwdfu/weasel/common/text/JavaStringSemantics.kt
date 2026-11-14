package wcwdfu.weasel.common.text

import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

// Kotlin also treats non-breaking spaces as blank; preserve the original Java input contract.
fun String.isJavaBlank(): Boolean = codePoints().allMatch(Character::isWhitespace)

@OptIn(ExperimentalContracts::class)
fun String?.isNullOrJavaBlank(): Boolean {
    contract { returns(false) implies (this@isNullOrJavaBlank != null) }
    return this == null || isJavaBlank()
}
