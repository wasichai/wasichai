package wasichai.core.api

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import wasichai.core.data.RecordWrite
import wasichai.core.data.RecordWriteGuard
import wasichai.test.WasichaiIntegrationTest
import java.util.concurrent.ConcurrentLinkedQueue

// ADR-091: a related read asks for READ on both objects, a guard sees only the object's own attributes, a record held
// by a required field answers 409, and an organization whose objects point at each other can be deleted
@Import(RecordApiConsistencyTest.GuardConfig::class)
class RecordApiConsistencyTest : WasichaiIntegrationTest() {
    class SeenKeys : RecordWriteGuard {
        val seen = ConcurrentLinkedQueue<Set<String>>()

        override suspend fun beforeWrite(change: RecordWrite) {
            change.attributes?.let { seen += it.keys.toSet() }
        }
    }

    @TestConfiguration
    class GuardConfig {
        @Bean
        fun seenKeys() = SeenKeys()
    }

    @Autowired
    private lateinit var guard: SeenKeys

    private val mapper = JsonMapper.builder().build()
    private lateinit var admin: String
    private lateinit var parent: String
    private lateinit var child: String

    @BeforeEach
    fun setUp() {
        admin = bearer()
        parent = uniqueName("parent")
        child = uniqueName("child")
        createObject(parent)
        createObject(child)
    }

    @Test
    fun `a related read by foreign key asks for READ on both objects, from either end`() {
        val rel = relate("MANY_TO_ONE", child, parent, "parent_ref")
        val p = createRecord(parent, mapOf("nombre" to "P"))
        val c = createRecord(child, mapOf("nombre" to "C", "parent_ref" to p))
        val onlyParent = reader(parent)
        val onlyChild = reader(child)
        val both = reader(parent, child)

        assertThat(related(onlyParent, parent, p, rel).status).isEqualTo(403)
        assertThat(related(onlyChild, child, c, rel).status).isEqualTo(403)
        // the same answer as the other object's own list
        assertThat(send(HttpMethod.GET, "/api/objects/$child/records", onlyParent).status).isEqualTo(403)
        listOf(both, admin).forEach { token ->
            assertThat(related(token, parent, p, rel).ids()).containsExactly(c)
            assertThat(related(token, child, c, rel).ids()).containsExactly(p)
        }
    }

    @Test
    fun `a related read over a join table asks for READ on both objects`() {
        val rel = relate("MANY_TO_MANY", parent, child, null)
        val p = createRecord(parent, mapOf("nombre" to "P"))
        val c = createRecord(child, mapOf("nombre" to "C"))
        assertThat(send(HttpMethod.POST, "/api/objects/$parent/records/$p/related/$rel", admin, mapOf("otherId" to c)).status).isEqualTo(204)

        assertThat(related(reader(parent), parent, p, rel).status).isEqualTo(403)
        assertThat(related(reader(child), child, c, rel).status).isEqualTo(403)
        assertThat(related(reader(parent, child), parent, p, rel).ids()).containsExactly(c)
    }

    @Test
    fun `a related read from an object to itself needs the one READ, in both directions`() {
        val rel = relate("MANY_TO_ONE", parent, parent, "boss")
        val top = createRecord(parent, mapOf("nombre" to "Top"))
        val low = createRecord(parent, mapOf("nombre" to "Low", "boss" to top))
        val token = reader(parent)
        assertThat(related(token, parent, low, rel).ids()).containsExactly(top)
        assertThat(related(token, parent, top, rel, "?direction=inverse").ids()).containsExactly(low)
    }

    @Test
    fun `POST and PUT ignore keys the object does not have, and a guard never sees them`() {
        val extra = mapOf("nombre" to "A", "nothing" to "x", "rel:nothing" to null)
        guard.seen.clear()
        val id = createRecord(parent, extra)
        assertThat(send(HttpMethod.PUT, "/api/objects/$parent/records/$id", admin, mapOf("attributes" to extra)).status).isEqualTo(200)
        assertThat(guard.seen).hasSize(2).allSatisfy { assertThat(it).containsExactly("nombre") }
        // a PATCH still says so
        assertThat(send(HttpMethod.PATCH, "/api/objects/$parent/records/$id", admin, mapOf("attributes" to extra)).status).isEqualTo(400)
    }

    @Test
    fun `a record a required field points at answers 409 and stays, and goes once nothing points at it`() {
        val held = uniqueName("held")
        val fields = listOf(mapOf("name" to "owner", "type" to "RELATION", "relationTarget" to parent, "required" to true))
        val body = mapOf("name" to held, "label" to held, "pluralLabel" to held, "fields" to fields)
        assertThat(send(HttpMethod.POST, "/api/objects", admin, body).status).isEqualTo(201)
        val p = createRecord(parent, mapOf("nombre" to "P"))
        val c = createRecord(held, mapOf("owner" to p))

        val refused = send(HttpMethod.DELETE, "/api/objects/$parent/records/$p", admin)
        assertThat(refused.status).describedAs(refused.text).isEqualTo(409)
        assertThat(send(HttpMethod.GET, "/api/objects/$parent/records/$p", admin).status).isEqualTo(200)

        assertThat(send(HttpMethod.DELETE, "/api/objects/$held/records/$c", admin).status).isEqualTo(204)
        assertThat(send(HttpMethod.DELETE, "/api/objects/$parent/records/$p", admin).status).isEqualTo(204)
    }

    @Test
    fun `an organization whose objects point at each other can be deleted, and no other one changes`() {
        val slug = "t-" + uniqueName("").takeLast(10)
        val email = "$slug@wasichai.local"
        val tenant = mapOf("name" to "Tenant", "slug" to slug, "adminEmail" to email, "adminPassword" to PASSWORD)
        assertThat(send(HttpMethod.POST, "/api/organizations", admin, tenant).status).isEqualTo(201)
        val owner = bearer(email, PASSWORD)
        createObject(parent, owner)
        createObject(child, owner)
        relate("MANY_TO_ONE", child, parent, "parent_ref", owner)
        relate("MANY_TO_ONE", parent, child, "favourite", owner)
        relate("MANY_TO_ONE", parent, parent, "boss", owner)
        relate("MANY_TO_MANY", parent, child, null, owner)
        val p = createRecord(parent, mapOf("nombre" to "P"), owner)
        createRecord(child, mapOf("nombre" to "C", "parent_ref" to p), owner)

        // the seeded organization has the same shape and keeps it
        relate("MANY_TO_ONE", child, parent, "parent_ref")
        val gone = send(HttpMethod.DELETE, "/api/organizations/current", owner)
        assertThat(gone.status).describedAs(gone.text).isEqualTo(204)
        assertThat(send(HttpMethod.POST, "/api/auth/login", null, mapOf("email" to email, "password" to PASSWORD)).status).isEqualTo(401)
        val kept = createRecord(parent, mapOf("nombre" to "P"))
        createRecord(child, mapOf("nombre" to "C", "parent_ref" to kept))
    }

    private inner class Answer(
        val status: Int,
        val text: String
    ) {
        val json: JsonNode get() = mapper.readTree(text)

        fun ids(): List<String> {
            assertThat(status).describedAs(text).isEqualTo(200)
            return json.get("content").values().map { it.get("id").asString() }
        }
    }

    private fun createObject(
        name: String,
        token: String = admin
    ) {
        val body = mapOf("name" to name, "label" to name, "pluralLabel" to name, "fields" to listOf(mapOf("name" to "nombre", "type" to "TEXT")))
        assertThat(send(HttpMethod.POST, "/api/objects", token, body).status).isEqualTo(201)
    }

    private fun relate(
        type: String,
        source: String,
        target: String,
        fieldName: String?,
        token: String = admin
    ): String {
        val name = uniqueName("rel").take(30)
        val body = mapOf("name" to name, "label" to name, "type" to type, "source" to source, "target" to target, "fieldName" to fieldName)
        val made = send(HttpMethod.POST, "/api/relationships", token, body)
        assertThat(made.status).describedAs(made.text).isEqualTo(201)
        return name
    }

    private fun createRecord(
        obj: String,
        attributes: Map<String, Any?>,
        token: String = admin
    ): String {
        val made = send(HttpMethod.POST, "/api/objects/$obj/records", token, mapOf("attributes" to attributes))
        assertThat(made.status).describedAs(made.text).isEqualTo(201)
        return made.json.get("id").asString()
    }

    // a user whose one role reads only [objects]
    private fun reader(vararg objects: String): String {
        val role = "R" + uniqueName("").uppercase()
        val email = "${uniqueName("reader")}@wasichai.local"
        assertThat(send(HttpMethod.POST, "/api/roles", admin, mapOf("name" to role, "label" to "Reader")).status).isEqualTo(201)
        val grants = mapOf("permissions" to objects.map { mapOf("objectName" to it, "action" to "READ", "allowed" to true) })
        assertThat(send(HttpMethod.PUT, "/api/roles/$role/permissions", admin, grants).status).isEqualTo(200)
        val user = mapOf("email" to email, "displayName" to "Reader", "password" to PASSWORD, "roles" to listOf(role))
        assertThat(send(HttpMethod.POST, "/api/users", admin, user).status).isEqualTo(201)
        return bearer(email, PASSWORD)
    }

    private fun related(
        token: String,
        obj: String,
        id: String,
        relationship: String,
        query: String = ""
    ): Answer = send(HttpMethod.GET, "/api/objects/$obj/records/$id/related/$relationship$query", token)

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
        return Answer(result.status.value(), result.responseBody.orEmpty())
    }

    private companion object {
        const val PASSWORD = "caller-password"
    }
}
