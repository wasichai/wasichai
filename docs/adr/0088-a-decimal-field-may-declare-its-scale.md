# ADR-088: A DECIMAL field may declare its scale

**Status**: accepted · 2026-12-02 · adds ADR-031 D62 ([ADR-031](0031-deliberate-deviations-from-sapgis.md))

## Context

`DECIMAL` is an unbounded `numeric`, and its metadata says nothing about decimals. An app that keeps money or
engineering quantities cannot have the platform enforce them, a client cannot tell how many to show or accept, and
`1.5` and `1.50` are stored as two spellings unless every writer normalizes first. Through the generic CRUD nothing
does. ConstrucSoft rounds every amount and quantity to four places with its own code in each service and guard
([hneyra/construcsoft#81](https://github.com/hneyra/construcsoft/issues/81),
[#206](https://github.com/wasichai/wasichai/issues/206)).

## Decision

**`scale` on the field.** `FieldRequest`, `UpdateFieldRequest`, `FieldResponse` and declared models gain an optional
`scale`, 0 to 20, stored in `custom_fields.decimal_scale` (core `V24`, nullable `smallint` with a `CHECK`) and carried
in the field's audit snapshot. Only a `DECIMAL` field takes one: anything else is a `400` naming `scale`.

**Every write is rounded `HALF_UP` to it** in `FieldValueCodec`, the one path every write takes (API, `RecordService`,
`upsertAll`, modules), so a record has one spelling and a natural key compares as stored. A filter or criterion is not
rounded: it matches what is stored, and rounding `1.234` would find `1.23`.

**The column stays `numeric`.** No `numeric(p,s)` and no precision: changing a column's type rewrites the table in
every tenant, and precision has no user. So setting, changing or clearing the scale rewrites no stored value; a record
takes it the next time it is written. On update, left out keeps it and `-1` clears it (an `Int` has no blank).

**Only written when set**, like `timeZone` (ADR-063): a field without a scale has no `scale` key, so a model that
declares none reads exactly as before. `scale` joins the core field keys.

## Not done

- **Rounding what is stored** when a scale is set on a field with data. It would be one `UPDATE` per tenant table,
  outside the audit trail. Nobody asked for it; an app that needs it rewrites its records.
- **A `CURRENCY` type.** A scale is the part of it that had a user.

## Consequences

- An app declares `scale = 4` and drops its own rounding; every client reads how many decimals a field keeps.
- `custom_fields.decimal_scale` is a schema-parity deviation (D62). On a fresh database the `wasichai-gis` and
  `wasichai-files` columns move one place.
- wasichai-ui can read `field.scale` to format and validate a `DECIMAL` input; until it does, nothing changes there.
