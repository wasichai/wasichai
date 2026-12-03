package wasichai.core.metadata

import wasichai.core.common.ValidationException
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * A `DECIMAL` field's scale (issue 206, ADR-088): the digits after the point every write is rounded to, `HALF_UP`, so
 * `1.5`, `"1.50"` and `1.499999` written to a scale-2 field are all stored as `1.50`. The column stays `numeric`:
 * setting or changing the scale rewrites nothing already stored.
 */
object FieldScales {
    private const val PROPERTY = "scale"
    const val MAX = 20

    // what UpdateFieldRequest sends to clear it
    const val CLEAR = -1

    fun checked(
        type: FieldType,
        scale: Int?
    ): Int? {
        if (scale == null) return null
        if (type != FieldType.DECIMAL) {
            throw ValidationException("Only DECIMAL fields have a scale", PROPERTY, "a ${type.name} field has no scale")
        }
        if (scale !in 0..MAX) throw ValidationException("Invalid scale $scale", PROPERTY, "must be between 0 and $MAX")
        return scale
    }

    // an update: null leaves it, CLEAR drops it
    fun changed(
        type: FieldType,
        current: Int?,
        requested: Int?
    ): Int? =
        when (requested) {
            null -> current
            CLEAR -> null
            else -> checked(type, requested)
        }

    fun rounded(
        field: CustomField,
        value: BigDecimal
    ): BigDecimal = field.scale?.let { value.setScale(it, RoundingMode.HALF_UP) } ?: value
}
