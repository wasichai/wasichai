package wasichai.core.metadata

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import wasichai.core.common.ValidationException
import java.math.BigDecimal
import java.util.UUID

// issue 206, ADR-088
class FieldScalesTest {
    private fun field(scale: Int?) =
        CustomField(
            id = UUID.randomUUID(),
            objectId = UUID.randomUUID(),
            name = "precio",
            label = "Precio",
            type = FieldType.DECIMAL,
            columnName = "precio",
            required = false,
            unique = false,
            defaultValue = null,
            description = null,
            position = 0,
            enumOptions = null,
            relationTargetObjectId = null,
            visible = true,
            editable = true,
            scale = scale
        )

    @Test
    fun `the codec rounds half up to the field's scale, and keeps the value without one`() {
        assertThat(FieldValueCodec.toDatabase(field(2), "10.125")).isEqualTo(BigDecimal("10.13"))
        assertThat(FieldValueCodec.toDatabase(field(2), 1.5)).isEqualTo(BigDecimal("1.50"))
        assertThat(FieldValueCodec.toDatabase(field(0), "-2.5")).isEqualTo(BigDecimal("-3"))
        assertThat(FieldValueCodec.toDatabase(field(4), BigDecimal("3"))).isEqualTo(BigDecimal("3.0000"))
        assertThat(FieldValueCodec.toDatabase(field(null), "1.23456")).isEqualTo(BigDecimal("1.23456"))
    }

    @Test
    fun `only a DECIMAL field takes a scale, from 0 to 20`() {
        assertThat(FieldScales.checked(FieldType.DECIMAL, 0)).isEqualTo(0)
        assertThat(FieldScales.checked(FieldType.DECIMAL, 20)).isEqualTo(20)
        assertThat(FieldScales.checked(FieldType.TEXT, null)).isNull()
        listOf(FieldType.DECIMAL to 21, FieldType.DECIMAL to -1, FieldType.INTEGER to 2).forEach { (type, scale) ->
            assertThatThrownBy { FieldScales.checked(type, scale) }
                .isInstanceOf(ValidationException::class.java)
        }
    }

    @Test
    fun `an update leaves it on null, clears it on -1 and sets it otherwise`() {
        assertThat(FieldScales.changed(FieldType.DECIMAL, 4, null)).isEqualTo(4)
        assertThat(FieldScales.changed(FieldType.DECIMAL, 4, FieldScales.CLEAR)).isNull()
        assertThat(FieldScales.changed(FieldType.DECIMAL, null, 2)).isEqualTo(2)
    }
}
