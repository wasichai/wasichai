package wasichai.core.identity

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.withContext
import org.springframework.http.HttpStatus
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import wasichai.core.common.ForbiddenException
import wasichai.core.common.NotFoundException
import wasichai.core.common.UnauthorizedException
import wasichai.core.common.ValidationException
import wasichai.core.platform.Rows
import wasichai.core.platform.WasichaiSchemas

data class ChangePasswordRequest(
    @field:NotBlank val currentPassword: String,
    @field:NotBlank val newPassword: String
)

/** A person changes their own password, proving the current one (ADR-090). */
@Service
class OwnPasswordService(
    private val db: DatabaseClient,
    private val schemas: WasichaiSchemas,
    private val passwordEncoder: PasswordEncoder,
    private val passwordPolicy: PasswordPolicy,
    private val revocation: TokenRevocation,
    private val audit: AdminAudit
) {
    private val hashes = HashCheck(passwordEncoder)

    private class Account(
        val email: String,
        val displayName: String,
        val hash: String?
    )

    // UnauthorizedException on a wrong current password, so the throttle counts it
    @Transactional
    suspend fun change(
        caller: AuthenticatedUser,
        request: ChangePasswordRequest
    ) {
        val account = find(caller) ?: throw wrongPassword()
        if (!withContext(Dispatchers.Default) { hashes.matches(request.currentPassword, account.hash) }) throw wrongPassword()
        if (request.newPassword == request.currentPassword) {
            throw ValidationException("Request validation failed", "newPassword", "must be different from the current password")
        }
        val info = UserInfo(account.email, account.displayName, caller.organizationId)
        PasswordPolicy.enforce(passwordPolicy, request.newPassword, info, "newPassword")
        val encoded = withContext(Dispatchers.Default) { passwordEncoder.encode(request.newPassword) as String }
        // the hash that was checked is the one replaced: a password an administrator set meanwhile stays
        val updated =
            db
                .sql(
                    """
                    UPDATE ${schemas.metadata}.users SET password_hash = :hash, updated_at = now()
                    WHERE id = :id AND organization_id = :organizationId AND password_hash = :checked
                    """.trimIndent()
                ).bind("hash", encoded)
                .bind("id", caller.userId)
                .bind("organizationId", caller.organizationId)
                .bind("checked", account.hash!!)
                .fetch()
                .rowsUpdated()
                .awaitSingle()
        if (updated == 0L) throw wrongPassword()
        revocation.revoke(caller.organizationId, caller.userId)
        val before = linkedMapOf<String, Any?>("email" to account.email)
        audit.record(caller, AdminEntity.USER, caller.userId, AdminOperation.UPDATE, before, before + ("passwordChanged" to true))
    }

    private suspend fun find(caller: AuthenticatedUser): Account? =
        db
            .sql("SELECT email, display_name, password_hash FROM ${schemas.metadata}.users WHERE id = :id AND organization_id = :organizationId AND enabled")
            .bind("id", caller.userId)
            .bind("organizationId", caller.organizationId)
            .map { row, _ -> Account(Rows.string(row, "email"), Rows.string(row, "display_name"), Rows.stringOrNull(row, "password_hash")) }
            .one()
            .awaitFirstOrNull()

    private fun wrongPassword() = UnauthorizedException("The current password is wrong")
}

// oidc: passwords live in the realm, so the route is not there (404), as login
@RestController
@RequestMapping("/api/auth/me")
class OwnPasswordController(
    private val passwords: OwnPasswordService,
    private val throttle: LoginThrottle,
    private val currentUser: CurrentUser,
    private val oidc: Boolean = false
) {
    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun change(
        @Valid @RequestBody request: ChangePasswordRequest
    ) {
        if (oidc) throw NotFoundException("Not found")
        val caller = currentUser.require()
        if (caller.serviceAccount != null) throw ForbiddenException("A service account has no password")
        try {
            throttle.passwordChange(caller.userId) { passwords.change(caller, request) }
        } catch (_: UnauthorizedException) {
            // a 400, not a 401: the token is fine, and a client signs its user out on a 401
            throw ValidationException("Request validation failed", "currentPassword", "is wrong")
        }
    }
}
