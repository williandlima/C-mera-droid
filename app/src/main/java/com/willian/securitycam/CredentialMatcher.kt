package com.willian.securitycam

import java.security.MessageDigest

/**
 * Compara usuário/senha em tempo constante (via [MessageDigest.isEqual]) em vez
 * de `==` de String, que pode vazar informação por timing (a comparação de
 * String para no primeiro byte diferente).
 */
object CredentialMatcher {

    fun matches(
        providedUsername: String,
        providedPassword: String,
        expectedUsername: String,
        expectedPassword: String
    ): Boolean {
        if (expectedUsername.isEmpty() || expectedPassword.isEmpty()) return false

        val usernameMatches = MessageDigest.isEqual(
            providedUsername.toByteArray(Charsets.UTF_8),
            expectedUsername.toByteArray(Charsets.UTF_8)
        )
        val passwordMatches = MessageDigest.isEqual(
            providedPassword.toByteArray(Charsets.UTF_8),
            expectedPassword.toByteArray(Charsets.UTF_8)
        )
        return usernameMatches && passwordMatches
    }
}
