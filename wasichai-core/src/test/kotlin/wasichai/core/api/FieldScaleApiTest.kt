package wasichai.core.api

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.test.web.reactive.server.WebTestClient
import wasichai.test.WasichaiIntegrationTest

// issue 206: a DECIMAL field may declare its scale; every write is rounded HALF_UP to it, filters are not
class FieldScaleApiTest : WasichaiIntegrationTest() {
    private lateinit var objectName: String
    private lateinit var token: String

    @BeforeEach
    fun createObject() {
        objectName = uniqueName("partida")
        token = bearer()
        client
            .post()
            .uri("/api/objects")
            .header(HttpHeaders.AUTHORIZATION, token)
            .bodyValue(
                mapOf(
                    "name" to objectName,
                    "label" to "Partida",
                    "fields" to
                        listOf(
                            mapOf("name" to "codigo", "type" to "TEXT", "unique" to true),
                            mapOf("name" to "precio", "type" to "DECIMAL", "scale" to 2),
                            mapOf("name" to "cantidad", "type" to "DECIMAL")
                        )
                )
            ).exchange()
            .expectStatus()
            .isCreated
    }

    @Test
    fun `a scale given on create is read back, and a field without one has no such key`() {
        definition()
            .jsonPath("$.fields[?(@.name == 'precio')].scale")
            .isEqualTo(2)
            .jsonPath("$.fields[?(@.name == 'cantidad')].scale")
            .doesNotExist()
    }

    @Test
    fun `a write is rounded half up to the scale, and a field without one keeps what is sent`() {
        create(mapOf("codigo" to "a", "precio" to "10.125", "cantidad" to "1.23456"))
            .jsonPath("$.attributes.precio")
            .isEqualTo(10.13)
            .jsonPath("$.attributes.cantidad")
            .isEqualTo(1.23456)
        create(mapOf("codigo" to "b", "precio" to 7))
            .jsonPath("$.attributes.precio")
            .isEqualTo(7.00)
    }

    @Test
    fun `an update sets, changes and clears the scale, and leaving it out keeps it`() {
        updateField("cantidad", mapOf("scale" to 4))
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.scale")
            .isEqualTo(4)
        updateField("cantidad", mapOf("label" to "Cantidad"))
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.scale")
            .isEqualTo(4)
        updateField("precio", mapOf("scale" to -1))
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.scale")
            .doesNotExist()
        definition()
            .jsonPath("$.fields[?(@.name == 'cantidad')].scale")
            .isEqualTo(4)
            .jsonPath("$.fields[?(@.name == 'precio')].scale")
            .doesNotExist()
    }

    @Test
    fun `a scale on a TEXT field, or out of range, is a 400 on scale`() {
        listOf("codigo" to 2, "precio" to 21, "precio" to -2).forEach { (field, scale) ->
            updateField(field, mapOf("scale" to scale))
                .expectStatus()
                .isBadRequest
                .expectBody()
                .jsonPath("$.errors[0].field")
                .isEqualTo("scale")
        }
        client
            .post()
            .uri("/api/metadata/objects/$objectName/fields")
            .header(HttpHeaders.AUTHORIZATION, token)
            .bodyValue(mapOf("name" to "nota", "type" to "TEXT", "scale" to 2))
            .exchange()
            .expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.errors[0].field")
            .isEqualTo("scale")
        definition().jsonPath("$.fields[?(@.name == 'precio')].scale").isEqualTo(2)
    }

    private fun create(attributes: Map<String, Any?>): WebTestClient.BodyContentSpec =
        client
            .post()
            .uri("/api/objects/$objectName/records")
            .header(HttpHeaders.AUTHORIZATION, token)
            .bodyValue(mapOf("attributes" to attributes))
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody()

    private fun definition(): WebTestClient.BodyContentSpec =
        client
            .get()
            .uri("/api/objects/$objectName")
            .header(HttpHeaders.AUTHORIZATION, token)
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()

    private fun updateField(
        field: String,
        body: Map<String, Any?>
    ): WebTestClient.ResponseSpec =
        client
            .put()
            .uri("/api/metadata/objects/$objectName/fields/$field")
            .header(HttpHeaders.AUTHORIZATION, token)
            .bodyValue(body)
            .exchange()
}
