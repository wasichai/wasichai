-- a DECIMAL field's scale (issue 206, ADR-088): the digits after the point a write is rounded to, HALF_UP. null
-- for none, as every field stored before. the column keeps numeric without a type modifier, so setting or changing
-- it rewrites no stored value.
ALTER TABLE ${metadataSchema}.custom_fields ADD COLUMN decimal_scale smallint
    CONSTRAINT custom_fields_decimal_scale_valid CHECK (decimal_scale BETWEEN 0 AND 20);
