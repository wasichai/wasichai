# ADR-090: One email in several organizations, and a person's own password

**Status**: accepted · 2026-12-23 · adds ADR-031 D64 ([ADR-031](0031-deliberate-deviations-from-sapgis.md)) · builds
on [ADR-059](0059-token-revocation-login-limits-and-password-policy.md)

## Context

An email is unique per organization (`users_email_unique_per_org`), so one person may work in several. Sign-in took an
email and a password and looked for one account with that email across the installation. And only an administrator
could set a password, so a person kept the one they were handed.

## Decision

**The password says which account.** `POST /api/auth/login` checks the password against every enabled account with that
email and signs in to the one it opens. When it opens more than one, the answer is a `400` naming `organization`, which
only somebody with the right password sees. The body takes an optional `organization`, the slug, and then only that
organization's account is considered. An unknown slug is the `401` of a wrong password.

**Every sign-in runs at least one hash check**, against a decoy hash when there is no account to check, as
`POST /api/auth/token` already does (ADR-043). `HashCheck` holds it for both.

**`PUT /api/auth/me/password`** takes `currentPassword` and `newPassword` and answers `204`. The new one meets the
`PasswordPolicy` and differs from the current one. A wrong current password is a `400` on `currentPassword`, not a
`401`: the token is good, and a client signs its user out on a `401`. With `wasichai.security.login.enabled` wrong ones
are limited per user, `max-attempts` in a `window`. The change moves the user's revocation marker, so with revocation
on every token they hold stops working, the one that asked included, and they sign in again. It is an `UPDATE` in the
admin trail with `passwordChanged`, by the person themselves. A service account gets a `403`, and with
`wasichai.security.identity=oidc` the route is a `404`, as login is.

## Consequences

- No schema change and no change for an email with one account: same request, same answers.
- `UserRepository.findAllByEmail` is new; `findByEmail` stays for an app that uses it.
- The attempt limits count per email, whatever the organization.
- An app's screens need a form for it; wasichai-ui does not have one yet.
- Not here: making a person change a password an administrator set.
- Tested by `OwnPasswordApiTest`.
