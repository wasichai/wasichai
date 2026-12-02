-- a relationship over a RELATION field the object already had (issue 207, ADR-089): it adopts the field instead of
-- making one, and deleting it keeps the field and its values. true for what the relationship made, which is every
-- relationship stored before
ALTER TABLE ${metadataSchema}.relationships ADD COLUMN owns_field boolean NOT NULL DEFAULT true;
