package wasichai.core.api

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.test.context.TestPropertySource
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import wasichai.test.WasichaiIntegrationTest

// ADR-090: the same email in two organizations, and a person changing their own password
@TestPropertySource(
    properties = [
        "wasichai.security.jwt.revocation=true",
        "wasichai.security.login.enabled=true",
        "wasichai.security.login.max-attempts=3"
    ]
)
class OwnPasswordApiTest : WasichaiIntegrationTest() {
    private val mapper = JsonMapper.builder().build()
    private lateinit var admin: String

    @BeforeEach
    fun setUp() {
        admin = bearer()
    }

    @Test
    fun `the same email in two organizations signs in to the one its password opens`() {
        val email = newUser(FIRST)
        val slug = newTenant(email, SECOND)

        val here = login(email, FIRST)
        val there = login(email, SECOND)
        assertThat(here.status).isEqualTo(200)
        assertThat(there.status).isEqualTo(200)
        assertThat(user(here)["organizationId"]).isNotEqualTo(user(there)["organizationId"])
        assertThat(login(email, "neither-password").status).isEqualTo(401)
        // a slug narrows it: the other organization's password is wrong there
        assertThat(login(email, FIRST, slug).status).isEqualTo(401)
        assertThat(login(email, SECOND, slug.uppercase()).status).isEqualTo(200)
        assertThat(login(email, SECOND, "no-such-tenant").status).isEqualTo(401)
    }

    @Test
    fun `the same email and password in two organizations asks which`() {
        val email = newUser(FIRST)
        val slug = newTenant(email, FIRST)

        val ambiguous = login(email, FIRST)
        assertThat(ambiguous.status).isEqualTo(400)
        assertThat(errorFields(ambiguous)).containsExactly("organization")
        assertThat(login(email, FIRST, slug).status).isEqualTo(200)
        assertThat(login(email, FIRST, "demo").status).isEqualTo(200)
    }

    @Test
    fun `a disabled account does not get in the way of the other one`() {
        val email = newUser(FIRST)
        newTenant(email, FIRST)
        val id = user(login(email, FIRST, "demo"))["id"]
        assertThat(send(HttpMethod.PUT, "/api/users/$id", admin, mapOf("enabled" to false)).status).isEqualTo(200)

        val answer = login(email, FIRST)
        assertThat(answer.status).isEqualTo(200)
        assertThat(user(answer)["id"]).isNotEqualTo(id)
    }

    @Test
    fun `a person changes their own password, and every token they held stops working`() {
        val email = newUser(FIRST)
        val token = bearer(email, FIRST)
        assertThat(change(token, FIRST, SECOND).status).isEqualTo(204)

        assertThat(send(HttpMethod.GET, "/api/auth/me", token).status).isEqualTo(401)
        assertThat(login(email, FIRST).status).isEqualTo(401)
        val fresh = login(email, SECOND)
        assertThat(fresh.status).isEqualTo(200)

        // in the admin trail, without the password
        val trail = send(HttpMethod.GET, "/api/audit?objectName=admin:user&recordId=${user(fresh)["id"]}", admin)
        assertThat(trail.status).isEqualTo(200)
        assertThat(trail.text).contains("passwordChanged").doesNotContain(FIRST, SECOND)
    }

    @Test
    fun `a wrong current password is a 400, limited like a sign-in, and changes nothing`() {
        val email = newUser(FIRST)
        val token = bearer(email, FIRST)
        repeat(2) {
            val refused = change(token, "wrong-password", SECOND)
            assertThat(refused.status).isEqualTo(400)
            assertThat(errorFields(refused)).containsExactly("currentPassword")
        }
        assertThat(change(token, "wrong-password", SECOND).status).isEqualTo(429)
        assertThat(change(token, FIRST, SECOND).status).isEqualTo(429)
        assertThat(login(email, FIRST).status).isEqualTo(200)
    }

    @Test
    fun `the new password meets the policy and is not the current one`() {
        val token = bearer(newUser(FIRST), FIRST)
        val short = change(token, FIRST, "short")
        assertThat(short.status).isEqualTo(400)
        assertThat(errorFields(short)).containsExactly("newPassword")
        assertThat(errorFields(change(token, FIRST, FIRST))).containsExactly("newPassword")
        assertThat(send(HttpMethod.PUT, PATH, null, mapOf("currentPassword" to FIRST, "newPassword" to SECOND)).status).isEqualTo(401)
    }

    private class Answer(
        val status: Int,
        val text: String,
        val body: Map<String, Any?>
    )

    private fun newUser(password: String): String {
        val email = "${uniqueName("own")}@wasichai.local"
        val body = mapOf("email" to email, "displayName" to "Own", "password" to password, "roles" to emptyList<String>())
        assertThat(send(HttpMethod.POST, "/api/users", admin, body).status).isEqualTo(201)
        return email
    }

    private fun newTenant(
        adminEmail: String,
        adminPassword: String
    ): String {
        val slug = "t-" + uniqueName("").takeLast(10)
        val body = mapOf("name" to "Tenant", "slug" to slug, "adminEmail" to adminEmail, "adminPassword" to adminPassword)
        assertThat(send(HttpMethod.POST, "/api/organizations", admin, body).status).isEqualTo(201)
        return slug
    }

    private fun login(
        email: String,
        password: String,
        organization: String? = null
    ): Answer {
        val body = mapOf("email" to email, "password" to password) + (organization?.let { mapOf("organization" to it) } ?: emptyMap())
        return send(HttpMethod.POST, "/api/auth/login", null, body)
    }

    private fun change(
        token: String,
        current: String,
        new: String
    ): Answer = send(HttpMethod.PUT, PATH, token, mapOf("currentPassword" to current, "newPassword" to new))

    @Suppress("UNCHECKED_CAST")
    private fun user(answer: Answer): Map<String, Any?> = answer.body["user"] as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun errorFields(answer: Answer): List<Any?> = (answer.body["errors"] as List<Map<String, Any?>>).map { it["field"] }

    private fun send(
        method: HttpMethod,
        uri: String,
        token: String?,
        body: Any? = null
    ): Answer {
        val request = client.method(method).uri(uri)
        if (token != null) request.header(HttpHeaders.AUTHORIZATION, token)
        val result =
            (if (body != null) request.bodyValue(body) else request)
                .exchange()
                .expectBody(String::class.java)
                .returnResult()
        val text = result.responseBody.orEmpty()
        val json = if (text.startsWith("{")) mapper.readValue(text, object : TypeReference<Map<String, Any?>>() {}) else emptyMap()
        return Answer(result.status.value(), text, json)
    }

    private companion object {
        const val PATH = "/api/auth/me/password"
        const val FIRST = "first-password"
        const val SECOND = "second-password"
    }
}
