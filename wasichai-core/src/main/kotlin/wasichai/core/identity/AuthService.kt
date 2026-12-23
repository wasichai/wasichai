package wasichai.core.identity

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import wasichai.core.common.UnauthorizedException
import wasichai.core.common.ValidationException
import java.time.Instant

data class LoginResponse(
    val token: String,
    val expiresAt: Instant,
    val user: UserSummary
)

data class UserSummary(
    val id: String,
    val email: String,
    val displayName: String,
    val organizationId: String,
    val roles: List<String>
)

// throttle: attempt limits when wasichai.security.login.enabled (ADR-059); a pass-through otherwise.
// revocation: the caller's own marker, for logout.
@Service
class AuthService(
    private val users: UserRepository,
    private val roleQueries: RoleQueries,
    passwordEncoder: PasswordEncoder,
    private val jwtService: JwtService,
    private val throttle: LoginThrottle,
    private val revocation: TokenRevocation
) {
    private val hashes = HashCheck(passwordEncoder)

    // clientAddress: the request's remote address, the key of the per-client limit.
    // organization: the slug of the account's organization, needed only when the same email and password open several
    suspend fun login(
        email: String,
        password: String,
        clientAddress: String? = null,
        organization: String? = null
    ): LoginResponse {
        val normalized = email.trim().lowercase()
        val slug = organization?.trim()?.lowercase()?.ifEmpty { null }
        return throttle.login(normalized, clientAddress) { authenticate(normalized, password, slug) }
    }

    // every token the caller holds stops working, with revocation on. the marker moves either way
    suspend fun logout(caller: AuthenticatedUser) {
        revocation.revoke(caller.organizationId, caller.userId)
    }

    private suspend fun authenticate(
        email: String,
        password: String,
        organization: String?
    ): LoginResponse {
        // an email is unique per organization, so it may name several accounts: the password says which (ADR-090)
        val matching = users.findAllByEmail(email, organization).filter { it.passwordHash != null && it.enabled }.matching(password)
        if (matching.isEmpty()) throw invalidCredentials()
        if (matching.size > 1) {
            throw ValidationException("The account exists in more than one organization", "organization", "is required: the organization's slug")
        }
        val user = matching.single()
        val roles = roleQueries.roleNamesOf(user.id)
        val issued = jwtService.issue(user, roles)
        return LoginResponse(
            token = issued.token,
            expiresAt = issued.expiresAt,
            user =
                UserSummary(
                    id = user.id.toString(),
                    email = user.email,
                    displayName = user.displayName,
                    organizationId = user.organizationId.toString(),
                    roles = roles
                )
        )
    }

    // the accounts this password opens. always at least one hash check, against a decoy when there is no account to check.
    // bcrypt is slow on purpose: off the event loop, or a burst of logins stalls every request
    private suspend fun List<User>.matching(password: String): List<User> =
        withContext(Dispatchers.Default) {
            if (isEmpty()) hashes.matches(password, null)
            filter { hashes.matches(password, it.passwordHash) }
        }

    // same error for unknown user and bad password. no account probing.
    private fun invalidCredentials() = UnauthorizedException("Invalid email or password")
}
