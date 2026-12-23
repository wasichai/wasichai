package wasichai.core.identity

import org.springframework.security.crypto.password.PasswordEncoder

/** A password or secret against a stored hash, at the same cost whether there is a hash or not. */
internal class HashCheck(
    private val encoder: PasswordEncoder
) {
    // hashed once, at startup, with the same encoder
    private val decoy: String = encoder.encode(ServiceAccountSecrets.generate()) as String

    // blocking and slow: call it off the event loop. an encoder may throw on input it cannot hash (bcrypt past
    // 72 bytes): that is a mismatch, not a 500
    fun matches(
        raw: String,
        hash: String?
    ): Boolean {
        val matched = runCatching { encoder.matches(raw, hash ?: decoy) }.getOrDefault(false)
        return hash != null && matched
    }
}
