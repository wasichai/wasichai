package wasichai.core.metadata

import io.r2dbc.spi.Row
import io.r2dbc.spi.RowMetadata
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import wasichai.core.common.ValidationException
import wasichai.core.platform.Rows
import wasichai.core.platform.WasichaiSchemas
import wasichai.core.platform.bindNullable
import java.util.UUID

enum class RelationshipType {
    ONE_TO_ONE,
    ONE_TO_MANY,
    MANY_TO_ONE,
    MANY_TO_MANY;

    // which side carries the foreign key column
    val fkOnSource: Boolean
        get() = this == MANY_TO_ONE || this == ONE_TO_ONE

    val fkOnTarget: Boolean
        get() = this == ONE_TO_MANY

    val usesJoinTable: Boolean
        get() = this == MANY_TO_MANY

    companion object {
        fun parse(raw: String): RelationshipType =
            entries.firstOrNull { it.name == raw.uppercase() }
                ?: throw ValidationException(
                    "Unknown relationship type '$raw'",
                    "type",
                    "must be one of ${entries.joinToString(", ") { it.name }}"
                )
    }
}

// which way a relationship is walked. only a relationship from an object to itself has two ways from
// one record, so only there does inverse mean something; elsewhere the object already says which end.
enum class RelationshipDirection {
    FORWARD,
    INVERSE;

    // how the api spells it
    val wire: String get() = name.lowercase()

    // on a self-relationship: does this direction stand on the source end? forward is the end the
    // read always walked (#61 keeps it): the source, but the target for ONE_TO_MANY (its key sits there)
    fun fromSource(type: RelationshipType): Boolean = (this == FORWARD) == (type != RelationshipType.ONE_TO_MANY)

    companion object {
        const val PARAMETER = "direction"

        // strict, like count: a typo must not quietly walk the other way. null is the default, forward.
        fun parse(raw: String?): RelationshipDirection =
            when (raw?.trim()?.lowercase()) {
                null, "forward" -> FORWARD
                "inverse" -> INVERSE
                else -> throw ValidationException("Invalid direction '$raw'", PARAMETER, "must be forward or inverse")
            }
    }
}

data class Relationship(
    val id: UUID,
    val organizationId: UUID,
    val name: String,
    val label: String,
    val inverseLabel: String?,
    val type: RelationshipType,
    val sourceObjectId: UUID,
    val targetObjectId: UUID,
    val relationFieldId: UUID?,
    val joinTable: String?,
    // label and inverseLabel per language tag; the single texts stay the fallback (ADR-078)
    val labels: LocalizedText = emptyMap(),
    val inverseLabels: LocalizedText = emptyMap(),
    // the app's declared model that owns it, null when a person made it (ADR-081)
    val declaredBy: String? = null,
    // false: its field was on the object before it and stays when it is deleted (ADR-089)
    val ownsField: Boolean = true
) {
    // source and target are one object: a parent unit, a previous version, a duplicate-of
    val selfReferencing: Boolean get() = sourceObjectId == targetObjectId
}

private const val RELATIONSHIP_COLUMNS =
    "id, organization_id, name, label, inverse_label, type, source_object_id, target_object_id, " +
        "relation_field_id, join_table, translations::text AS translations, declared_by, owns_field"

@Repository
class RelationshipRepository(
    private val db: DatabaseClient,
    private val schemas: WasichaiSchemas,
    // defaulted: an app that built one before keeps compiling
    objectMapper: ObjectMapper = JsonMapper()
) {
    private val translations = TranslationsColumn(objectMapper)

    private fun translationsOf(relationship: Relationship): String =
        translations.write(mapOf("labels" to relationship.labels, "inverseLabels" to relationship.inverseLabels))

    suspend fun insert(relationship: Relationship): Relationship =
        db
            .sql(
                """
                INSERT INTO ${schemas.metadata}.relationships
                    (id, organization_id, name, label, inverse_label, type, source_object_id,
                     target_object_id, relation_field_id, join_table, translations, declared_by, owns_field)
                VALUES (:id, :organizationId, :name, :label, :inverseLabel, :type, :sourceObjectId,
                        :targetObjectId, :relationFieldId, :joinTable, CAST(:translations AS jsonb), :declaredBy, :ownsField)
                RETURNING $RELATIONSHIP_COLUMNS
                """.trimIndent()
            ).bind("id", relationship.id)
            .bind("organizationId", relationship.organizationId)
            .bind("name", relationship.name)
            .bind("label", relationship.label)
            .bindNullable("inverseLabel", relationship.inverseLabel)
            .bind("type", relationship.type.name)
            .bind("sourceObjectId", relationship.sourceObjectId)
            .bind("targetObjectId", relationship.targetObjectId)
            .bindNullable("relationFieldId", relationship.relationFieldId)
            .bindNullable("joinTable", relationship.joinTable)
            .bind("translations", translationsOf(relationship))
            .bindNullable("declaredBy", relationship.declaredBy)
            .bind("ownsField", relationship.ownsField)
            .map(::map)
            .one()
            .awaitSingle()

    suspend fun findAll(organizationId: UUID): List<Relationship> =
        db
            .sql("SELECT $RELATIONSHIP_COLUMNS FROM ${schemas.metadata}.relationships WHERE organization_id = :org ORDER BY label")
            .bind("org", organizationId)
            .map(::map)
            .all()
            .asFlow()
            .toList()

    suspend fun findByName(
        organizationId: UUID,
        name: String
    ): Relationship? =
        db
            .sql("SELECT $RELATIONSHIP_COLUMNS FROM ${schemas.metadata}.relationships WHERE organization_id = :org AND name = :name")
            .bind("org", organizationId)
            .bind("name", name)
            .map(::map)
            .one()
            .awaitFirstOrNull()

    // only the labels and the owner. what backs a relationship never moves: see RelationshipService.update.
    suspend fun update(relationship: Relationship): Relationship =
        db
            .sql(
                """
                UPDATE ${schemas.metadata}.relationships
                SET label = :label, inverse_label = :inverseLabel, translations = CAST(:translations AS jsonb), declared_by = :declaredBy
                WHERE id = :id
                RETURNING $RELATIONSHIP_COLUMNS
                """.trimIndent()
            ).bind("id", relationship.id)
            .bind("label", relationship.label)
            .bindNullable("inverseLabel", relationship.inverseLabel)
            .bind("translations", translationsOf(relationship))
            .bindNullable("declaredBy", relationship.declaredBy)
            .map(::map)
            .one()
            .awaitSingle()

    // both directions: a relationship shows up on the detail page of either object
    suspend fun findForObject(
        organizationId: UUID,
        objectId: UUID
    ): List<Relationship> =
        db
            .sql(
                """
                SELECT $RELATIONSHIP_COLUMNS FROM ${schemas.metadata}.relationships
                WHERE organization_id = :org AND (source_object_id = :objectId OR target_object_id = :objectId)
                ORDER BY label
                """.trimIndent()
            ).bind("org", organizationId)
            .bind("objectId", objectId)
            .map(::map)
            .all()
            .asFlow()
            .toList()

    suspend fun delete(id: UUID) {
        db
            .sql("DELETE FROM ${schemas.metadata}.relationships WHERE id = :id")
            .bind("id", id)
            .fetch()
            .rowsUpdated()
            .awaitSingle()
    }

    suspend fun tableExists(table: String): Boolean =
        db
            .sql("SELECT 1 FROM information_schema.tables WHERE table_schema = :schema AND table_name = :table")
            .bind("schema", schemas.data)
            .bind("table", table)
            .map { _, _ -> true }
            .one()
            .awaitFirstOrNull() ?: false

    private fun map(
        row: Row,
        metadata: RowMetadata
    ): Relationship {
        val texts = translations.read(Rows.stringOrNull(row, "translations"))
        return Relationship(
            id = Rows.uuid(row, "id"),
            organizationId = Rows.uuid(row, "organization_id"),
            name = Rows.string(row, "name"),
            label = Rows.string(row, "label"),
            inverseLabel = Rows.stringOrNull(row, "inverse_label"),
            type = RelationshipType.valueOf(Rows.string(row, "type")),
            sourceObjectId = Rows.uuid(row, "source_object_id"),
            targetObjectId = Rows.uuid(row, "target_object_id"),
            relationFieldId = Rows.uuidOrNull(row, "relation_field_id"),
            joinTable = Rows.stringOrNull(row, "join_table"),
            labels = texts.texts("labels"),
            inverseLabels = texts.texts("inverseLabels"),
            declaredBy = Rows.stringOrNull(row, "declared_by"),
            ownsField = Rows.bool(row, "owns_field")
        )
    }
}
