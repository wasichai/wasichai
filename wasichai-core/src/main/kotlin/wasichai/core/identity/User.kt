package wasichai.core.identity

import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import wasichai.core.platform.Rows
import wasichai.core.platform.WasichaiSchemas
import wasichai.core.platform.bindNullable
import java.time.Instant
import java.util.UUID

data class User(
    val id: UUID,
    val organizationId: UUID,
    val email: String,
    // null: signs in through the identity provider only
    val passwordHash: String?,
    val displayName: String,
    val enabled: Boolean = true,
    val createdAt: Instant? = null,
    val updatedAt: Instant? = null,
    // revocation marker (ADR-059): a token issued before it is refused when revocation is on
    val tokensValidAfter: Instant? = null,
    // the provider's subject, null for a local user
    val externalSubject: String? = null
)

data class Role(
    val id: UUID,
    val organizationId: UUID,
    val name: String,
    val label: String,
    val ownRecordsOnly: Boolean = false,
    val createdAt: Instant? = null
)

// what login needs. plain sql: a @Table annotation cannot follow a configurable schema.
@Repository
class UserRepository(
    private val db: DatabaseClient,
    private val schemas: WasichaiSchemas
) {
    /**
     * The one account with [email], null when there is none. An email is unique per organization, not across them:
     * with more than one account this fails. Sign-in uses [findAllByEmail].
     */
    suspend fun findByEmail(email: String): User? = findAllByEmail(email).also { check(it.size <= 1) { "more than one account" } }.firstOrNull()

    // every account with [email], oldest first, each in its own organization (ADR-090). a slug narrows it to that one
    suspend fun findAllByEmail(
        email: String,
        organizationSlug: String? = null
    ): List<User> =
        db
            .sql(
                "SELECT u.id, u.organization_id, u.email, u.password_hash, u.display_name, u.enabled, u.created_at, u.updated_at, " +
                    "u.tokens_valid_after, u.external_subject FROM ${schemas.metadata}.users u " +
                    "JOIN ${schemas.metadata}.organizations o ON o.id = u.organization_id " +
                    "WHERE u.email = :email AND (:slug::text IS NULL OR o.slug = :slug) ORDER BY u.created_at, u.id"
            ).bind("email", email)
            .bindNullable("slug", organizationSlug)
            .map { row, _ ->
                User(
                    id = Rows.uuid(row, "id"),
                    organizationId = Rows.uuid(row, "organization_id"),
                    email = Rows.string(row, "email"),
                    passwordHash = Rows.stringOrNull(row, "password_hash"),
                    displayName = Rows.string(row, "display_name"),
                    enabled = Rows.bool(row, "enabled"),
                    createdAt = Rows.instantOrNull(row, "created_at"),
                    updatedAt = Rows.instantOrNull(row, "updated_at"),
                    tokensValidAfter = Rows.instantOrNull(row, "tokens_valid_after"),
                    externalSubject = Rows.stringOrNull(row, "external_subject")
                )
            }.all()
            .collectList()
            .awaitSingle()
}
