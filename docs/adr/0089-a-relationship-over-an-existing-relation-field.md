# ADR-089: A relationship over an existing RELATION field

**Status**: proposed · 2026-12-02 · adds ADR-031 D63 ([ADR-031](0031-deliberate-deviations-from-sapgis.md))

## Context

A relationship with a foreign key (`MANY_TO_ONE`, `ONE_TO_MANY`, `ONE_TO_ONE`) always made its own `RELATION` field.
An object that already declares the key as a field, as every declared model does for its required parents, could not
have one: the create was a `409` because the field existed, and a field made by the relationship cannot be
`required`. Without the relationship there is no related list and no relationship API from the parent. ConstrucSoft
declares every key as a required field and so had no related tabs
([hneyra/construcsoft#85](https://github.com/hneyra/construcsoft/issues/85),
[#207](https://github.com/wasichai/wasichai/issues/207)).

## Decision

**An existing field is adopted.** When `fieldName` names a field the key's object already has, the relationship
stands on it, with no DDL, if it is a `RELATION` to the other end, no other relationship uses it and, for
`ONE_TO_ONE`, it is `unique`. Anything else is still a `409`, now saying why.

**What it did not make, it does not drop.** `relationships.owns_field` (core `V25`, `NOT NULL DEFAULT true`, so every
relationship stored before keeps today's behaviour) is `false` for an adopted field. Deleting such a relationship
keeps the field and its values; the API answers `"ownsField": false` only then. Deleting the field while the
relationship stands is a `409`, as it is for a field a relationship made.

**Declared models need nothing new**: they ensure fields before relationships, so a model that declares its required
key and a relationship with that `fieldName` gets the relationship over it.

## Consequences

- An object can declare its keys as it wants them (required, labelled) and still have related lists.
- `relationships.owns_field` is a schema-parity deviation (D63).
