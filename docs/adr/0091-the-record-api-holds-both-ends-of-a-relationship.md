# ADR-091: The record API holds both ends of a relationship to the same rules

**Status**: accepted · 2026-12-23 · adds ADR-031 D65 ([ADR-031](0031-deliberate-deviations-from-sapgis.md))

## Context

Four places where the record API answered differently from the rest of it
([#210](https://github.com/wasichai/wasichai/issues/210)): a related read asked for `READ` on the object it starts
from only; a `POST` or `PUT` with keys the object does not have ignored them when storing, but a `RecordWriteGuard`
received them; deleting a record that a `required` `RELATION` field points at was a `500`; and an organization with
`RELATION` fields between its objects could not be deleted.

## Decision

- **A related read needs `READ` on both objects.** `GET .../related/{relationship}` and the assistant's
  `related_records` tool check the object the rows belong to as well, with the `403` its own list gives. A
  self-relationship needs the one. `relatedRows`, which has no caller (ADR-016), is unchanged.
- **Unknown keys are dropped at the door.** They are still ignored on `POST` and `PUT`, and a `PATCH` still refuses
  them (ADR-051). Now a guard, a value provider and the store all see the same attributes: the object's own.
- **A delete a required field prevents is a `409`.** The record stays. The store maps it, so a delete inside an app's
  own transaction gets the same `ConflictException`, and that transaction is over, as after any failed statement.
- **Deleting an organization removes its `RELATION` fields first**, in the same transaction. The foreign key that
  protects a target object from being deleted on its own stays.

## Consequences

- An app whose roles read one object and relied on seeing another through a relationship must grant `READ` on both.
  `GET /api/objects/{object}/relationships` still lists the relationship, as metadata.
- A guard that looked at keys the object does not have no longer sees them. `rel:<name>` reaches a guard only from a
  link or unlink (ADR-040).
- No schema change.
- Tested by `RecordApiConsistencyTest`.
