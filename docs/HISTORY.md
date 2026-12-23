# Change history

Newest first. Architectural reasoning lives in `docs/adr/`; this file records what shipped.

## 2026-12-23 — One email in several organizations, and a person's own password

`POST /api/auth/login` signs in to the account the password opens when an email has one in several organizations, and
takes an optional `organization` (the slug) for when it opens more than one (`400` naming it otherwise). It always runs
a hash check. New `PUT /api/auth/me/password` `{ currentPassword, newPassword }` → `204`: the policy applies, wrong
current passwords are limited like sign-ins, the caller's tokens are revoked and the admin trail says so; `404` with
`oidc`. No schema change. ADR-090, ADR-031 D64.

## 2026-12-18 — r2dbc-postgresql floor at 1.1.4

Boot `4.2.0` manages r2dbc-postgresql `1.1.3`, which builds a new DNS resolver group on every connection and never
closes it (pgjdbc/r2dbc-postgresql#756): about 32 KiB of heap left behind per connection. An app whose `ClusterLock`
leases ran every few seconds filled its heap with resolvers in a few days. `1.1.4.RELEASE` shares the resolver per
event-loop group. The floor sits beside the SCRAM ones, in `wasichai.spring-module` and the BOM; drop it once Boot
catches up.

## 2026-12-02 — DECIMAL scale, and relationships over an existing field

Core `V24` adds `custom_fields.decimal_scale`: a `DECIMAL` field may declare `scale` (0 to 20) on create, update
(`-1` clears it) and in a declared model, and every write is rounded `HALF_UP` to it; filters are not, and no stored
value is rewritten. `FieldResponse` carries `scale` only when set. Core `V25` adds `relationships.owns_field`: a
relationship whose `fieldName` names an existing `RELATION` field to the other end stands on it instead of a `409`,
answers `"ownsField": false`, and deleting it keeps the field. ADR-088, ADR-089 (issues 206, 207).

## 2026-11-25 — Spring Boot 4.2.0

Boot `4.1.3` → `4.2.0`, which brings Spring Framework `7.1.0`, Spring Security `7.2.0`, Reactor `2026.0.0` and
Kotlin `2.4.21` (already ours). The logback floor on the `ktlint*` tool classpath follows Boot's line to `1.6.6`. Boot
`4.2.0` still manages Jackson `2.21.8` / `3.1.8`, so the Jackson, SCRAM and embabel floors stay. Framework `7.1`
stopped filling in a problem's `instance` for a `ProblemDetail` a handler returns; core puts it back with an
`ErrorResponse.Interceptor` (`ProblemInstance`), so every error body still carries the request path. No API or
behaviour change.

## 2026-11-24 — The assistant remembers, takes an app's tools and a model per user

`wasichai-agent` migrates its own tables (V1: `agent_conversations`, `agent_messages`, `agent_user_settings`).
`GET/POST /api/agent/conversations`, `GET/PATCH/DELETE /api/agent/conversations/{id}` and
`POST /api/agent/conversations/{id}/messages` keep each user's conversations, owner only (`404` otherwise); a question in
a conversation is asked with the last `wasichai.agent.history-turns` (10) answered exchanges, text only. An app adds
read-only tools with `AgentToolContributor` (through `AgentToolScope.call`: as the caller, filtered, recorded) and rules
with `AgentInstructions`. `wasichai.agent.models` lists the models a user may pick with `GET/PUT /api/agent/settings`;
`status` now reports the caller's model and `models`. `/ask` is unchanged. In wasichai-ui, `@wasichai/agent`'s page lists
the user's conversations (`?c=<id>`), asks in the open one and offers a `ModelPicker`; the hooks are exported. ADR-087.

## 2026-11-16 — A realm client is the app's service account

With `identity=oidc`, `wasichai.security.oidc.service-accounts` lists the realm clients the app accepts, each with its
roles (`...SERVICEACCOUNTS_0_CLIENTID`, `..._0_ROLES_0` from the environment; boot fails on a bad or repeated client id,
no role or `ADMIN`). A client-credentials token with no `email`, an `azp` and `preferred_username` equal to
`service-account-<azp>` is that client's account: on its first token, under a cluster lock, the app creates the
`service_accounts` row of the token's organization (`external_client_id`, `secret_hash` NULL, migration V23) and its
backing user, keeps its roles as configured and carries `service_account` as ADR-043. Every refusal is a `403` with a
reason; a wrong audience is a `401`. The administration lists it with `externalClientId` and read-only (`409` on roles,
rotating and, while configured, deleting); `POST /api/auth/token` with its id is `401`. A disabled account is cut off
within `roles-cache`. ADR-086, ADR-031 D60. Unlike the spec, the transaction operator is taken lazily and only enabled
accounts are cached. With `identity: oidc` and nothing configured, a Keycloak client-credentials token still gets `403`,
now with the reason `client <azp> is not a service account of this app` instead of `you have no access to this app; ask
its administrator`.

**Upgrade.** During a rolling deploy, a 2.1.0 pod given a realm account's id at `POST /api/auth/token` answers `500`
(its secret hash is null) once a new pod has created a realm row; transient.

## 2026-11-16 — An app declares its roles in code

`DeclaredModel.roles` (`DeclaredRole`) is ensured in every tenant at startup and on provisioning, after the model's
objects, relationships and actions and in the same run; the declaration is the whole role, a person's role of that name
is taken over, a grant the tenant cannot hold leaves that role as it was and is reported, and a role removed from the
code is released. A name is `^[A-Z][A-Z0-9_]{1,48}$`, never `ADMIN`, never granting `MANAGE_ORGANIZATION` or
`MANAGE_TENANTS`, in one model only, or the context does not start. `roles.declared_by` (V23) locks it: a person's
`PUT`, `DELETE`, permissions or field permissions on it is a `409`; assigning it is not a change. `RoleResponse` carries
`declaredBy`. ADR-085, ADR-031 D59.

**Upgrade.** `PermissionEntry` and `FieldPermissionEntry` moved from `wasichai.core.admin` to `wasichai.core.metadata`
(source break for Kotlin or Java code importing them; no known consumer); the JSON is unchanged.

## 2026-11-16 — The UI signs people in through the domain's identity provider

`@wasichai/core` reads `GET /api/auth/config` at start: `local` (or an older backend without the route) keeps the login
form; `oidc` signs people in through the domain's Keycloak realm with `oidc-client-ts` (Authorization Code with PKCE,
scope `openid organization`, `/auth/callback`), keeps the session per tab in `sessionStorage`, renews the access token
through one shared refresh, retries a `401` once after a refresh, and signs out at the realm. The signed-in user comes
from `/api/auth/me`; a person the app has not invited sees the backend's reason on a full-page screen. The users screen
in `oidc` invites without a password, shows whether each person is linked and offers «Desvincular» for an account the
realm recreated. The API client takes a `TokenSource` (`setTokenSource`) and `fetchAuthConfig` is exported. Local mode
is unchanged.

## 2026-11-16 — People sign in through the domain's identity provider (`oidc`)

`wasichai.security.identity` is `local` (the default: passwords and tokens of the app, nothing changes) or `oidc`, where
a Keycloak realm signs people in and the app only checks its tokens. With `oidc`, `wasichai.security.oidc.issuer-uri`
(no trailing slash) and `client-id` (also the audience a realm token must carry) are required, `jwk-set-uri` defaults to
`<issuer>/protocol/openid-connect/certs` and `roles-cache` (`5s`, `0` for none) bounds how stale a person's roles can be.
A realm token (RS256, `iss`, `aud`, timestamps checked) names exactly one organization in its `organization` claim, whose
alias is `organizations.slug`; the person enters only with a `users` row of that organization, linked by `sub`
(`users.external_subject`, migration V22) or, on the first sign-in, by the verified email (lower-cased; never a service
account's backing row). Roles still come from `user_roles`. `/api/users` answers carry `linked`, and
`PUT /api/users/{id}` takes `unlink: true` (oidc only, `400` in `local`) so a person whose realm account was recreated
links again by email. `wasichai.security.jwt.issuer` equal to `issuer-uri` refuses to boot. The app's own tokens
(service accounts) keep working beside the realm's; any other `iss` is a `401`. A person the app does not know gets a
`403` with the reason, from the chain, before any endpoint. In `oidc`,
`POST /api/auth/login` and `/logout` answer `404`, users and organization administrators are created without a password
(and a password in the request is a `400`), `password_hash` may be null, and `wasichai.seed.dev=true` refuses to boot.
[ADR-084](adr/0084-people-sign-in-through-the-domains-identity-provider.md), [authentication](security/authentication.md).

Two small notes for `local`, which is otherwise untouched: a missing `password` on `POST /api/users` and `adminPassword`
on `POST /api/organizations` is now a `400` `must not be blank` from the service, reported after other field errors
rather than together with them; and `GET /api/auth/config` is new and public (`{"mode":"local"}`).

## 2026-11-14 — Record screens inside an app's module, and stored views only with the views module

`RecordListPage`, `RecordDetailPage` and `RecordFormPage` of `@wasichai/core` take `objectName` (`recordId` on the
detail and the form), `routes` and `readOnly`, so an app shows the records of one of its objects inside its own module
([wasichai-ui#182](https://github.com/wasichai/wasichai-ui/issues/182)). `routes` (`RecordRoutes`: `records`, `record`,
`newRecord`) names route keys of the app's module; the links between list, detail and form come from the registry,
filled with the current route's params, `:object` and `:id`, and a missing `newRecord` means no create. Links to other
objects (a related list's «Editar», a `NAVIGATE` action) stay core's. `readOnly` takes away create, edit, delete, link
and unlink whatever the user may do, draws no write-policy notice, and hands `readOnly` to `recordListActions`,
`recordPanels`, page components and page actions: `@wasichai/workflow` then shows the state without transitions and
`@wasichai/documents` lists the issued documents without an issue. With a record the form edits it (`PUT`, «Editar
registro»); read only, an edit shows the record without a save and a create draws no form. Without props every screen
behaves as before.

**Breaking, for 2.0.0:** the record list asks `GET /api/objects/{object}/views` only when `@wasichai/views` is
registered, so an app without it no longer leaves a `404` in the browser console on every list; `useViews` reads a
`404` as no views, without a retry ([wasichai-ui#183](https://github.com/wasichai/wasichai-ui/issues/183)). An app
whose server runs `wasichai-views` registers `viewsModule()` to keep its saved views in the lists. ADR-031 D58,
[ADR-083](adr/0083-an-app-mounts-cores-record-screens-in-its-own-module.md). REST change: none.
New tests: cases in `RecordListPage.test.tsx`, `RecordDetailPage.test.tsx`, `RecordFormPage.test.tsx`,
`PageRenderer.test.tsx` and `RelatedList.links.test.tsx` (core), `module.test.tsx` (views), `TransitionAction.test.tsx`
and `WorkflowComponent.test.tsx` (workflow), and `RecordDocuments.test.tsx` (documents).

## 2026-11-14 — Objects an app declares in code, ensured by the platform

An app registers `DeclaredModel` beans: objects with their fields, indexes, uniques and flags, relationships and
declared actions, in the shapes the metadata API takes ([wasichai#165](https://github.com/wasichai/wasichai/issues/165);
[ADR-081](adr/0081-models-an-app-declares-in-code.md)). `DeclaredModels` ensures every model in every tenant of the
`TenantDirectory` once the app is ready, and in a tenant as it is provisioned, in that transaction: what is missing is
created, what differs and can change is changed, what matches is left alone (a second run writes nothing), and an
object or a relationship a person made under a declared name is taken over. A field of another type, a relation that
moved, a module type's settings or a relationship of another shape is reported in `DeclaredModelReport` and not
applied; a change the database refuses rolls back the tenant's model and is logged. One transaction per tenant and
model, under a cluster lock. The admin entries have no user and say `model:<name>` (`AdminAudit.recordPlatform`, new:
breaking for an app that implements `AdminAudit`). What a model owns carries `declaredBy`, answered on objects and
relationships, and the metadata API answers a person's change to it with a `409`. `V21__declared_models.sql` adds the
columns. ADR-031 D57. REST change: additive (`declaredBy`, the `409`). New tests: `DeclaredModelApiTest`,
`DeclaredModelsTest` and a case in `SchemaParityTest`.

## 2026-11-14 — A batch write by natural key

`RecordService.upsertAll(objectName, key, requests, reason, deleteMissing)` writes records identified by a unique
field or one of the object's composite unique constraints ([wasichai#163](https://github.com/wasichai/wasichai/issues/163);
[ADR-080](adr/0080-a-batch-write-by-natural-key.md)): what no record carries is created as `createAll` creates it, what
reads otherwise is patched, and what already reads as sent is neither written, audited nor told. Values compare as a
read answers them. `deleteMissing` deletes every record in the caller's reach the list leaves out. Deletes, then
updates, then creates. A missing, `null` or repeated key, a key that is no attribute and a person's read-only key are
refused before the first write; `CREATE`, `UPDATE` and `DELETE` are checked as needed. One transaction, the caller's or
its own; it works as the platform and is in process only. `UpsertResult` counts what was created, updated, unchanged
and deleted, and carries one record per request. REST change: none. New tests: `RecordUpsertApiTest`.

## 2026-11-14 — An object says what its record writes leave in the audit log

An object takes `auditMode`: `FULL` (the default, as before), `OPERATION` (the entry, who, when and why, without the
states) or `NONE` (no entry); a field takes `audited: false`, which keeps its value out of both states, which then name
it under `_omitted` ([wasichai#164](https://github.com/wasichai/wasichai/issues/164);
[ADR-079](adr/0079-what-a-record-write-leaves-in-the-audit-log.md)). The history lists what changed of the rest and
answers `omitted`. The mode covers `RecordService`, automations, workflow transitions and links; a document's `ISSUE`
entry always stays. Both flags change through the metadata API (`MANAGE_METADATA`, an admin entry), keep their value
when an update leaves them out, and are written in a response only when set. `AuditService.recordWrite` is the one
path. `V20__audit_modes.sql` adds the columns. ADR-031 D56. REST change: additive (`auditMode`, `audited`, `omitted`).
New tests: `AuditModeApiTest`, `AuditStatesTest` and a case in `SchemaParityTest`.

## 2026-11-14 — A read-only field is the platform's to write, and the codec takes Kotlin values

`editable: false` limits people, not the platform ([wasichai#166](https://github.com/wasichai/wasichai/issues/166);
[ADR-082](adr/0082-a-read-only-field-limits-people-not-the-platform.md)): inside `asPlatform` a create, a `PUT` and a
`PATCH` write the read-only fields they send, where the store dropped them without a word, and one a `PUT` leaves out
keeps its value. A person's create that sends a non-`null` value for a read-only field is a `403` naming it, as a
`PATCH` already was; a key a `RecordValueProvider` fixes passes, and a person's `PUT` still ignores them. Breaking, for
2.0.0. The codec takes a `java.util.UUID` for `UUID` and `RELATION`, a `LocalDate` for `DATE`, and an `OffsetDateTime`,
`ZonedDateTime` or `Instant` for `DATETIME`, beside their text
([wasichai#167](https://github.com/wasichai/wasichai/issues/167)). ADR-031 D55. REST change: a `403` where a value was
dropped. New tests: `PlatformFieldWriteApiTest` and cases in `FieldValueCodecTest` and
`RecordServiceValueProviderTest`.

## 2026-11-03 — wasichai-ui shows the model in the user's language

`@wasichai/core` picks the per-language texts of ADR-078 as it does workflow labels: the active language, its primary
subtag, then the single text ([wasichai-ui#140](https://github.com/wasichai/wasichai-ui/issues/140)). The record list,
detail and form, related lists, the dashboard and the history follow it, and so do `DynamicForm` and `DataTable` for
any definition: an `ENUM` option shows its text and keeps its value, the client validation messages are translated
(`validation.*`), and a language change redraws without a reload. The object editor edits one text per language of
`config.languages` for the object, its fields and their options. The helpers (`localizedText`, `fieldLabel`,
`enumOptionLabel`, `useLocalizedDefinition`…) are exported. A server without the maps renders as before. REST
change: none. New tests: `localizedMetadata.test.tsx` and cases in `ObjectEditorPage.test.tsx` and
`RelatedList.test.tsx`.

## 2026-11-03 — Objects, fields, enum options and relationships carry their texts per language

An object (`labels`, `pluralLabels`, `descriptions`), a field (`labels`, `descriptions`), an `ENUM` field's options
(`enumOptionLabels`: option → language → text) and a relationship (`labels`, `inverseLabels`) take a text per language
tag beside the single ones, which keep their meaning and stay the fallback; the client picks the language, as for
workflow labels ([wasichai#155](https://github.com/wasichai/wasichai/issues/155);
[ADR-078](adr/0078-per-language-metadata-texts-resolved-by-the-client.md)). A key that is not a language tag is a `400`
naming the map, a blank text drops its language, and an option key that is no option of the field is a `400` on
`enumOptionLabels`; the stored value and its check read only `enumOptions`, and an option removed takes its texts with
it. On update a map left out is kept and a map sent replaces it, so applying a model twice changes nothing.
`V19__translations.sql` adds one `translations` jsonb per table, `{}` for what was stored before. A response writes a
map only when it holds something; a related side adds `labels` and `objectLabels`. Field permissions apply unchanged.
A difference from the original, ADR-031 D54; the column is a known schema-parity deviation. REST change: additive.
New tests: `LocalizedTextsTest`, `MetadataTranslationsApiTest` and cases in `MetadataJsonTest` and
`RelationshipSideTest`.

## 2026-11-03 — Shell, dialogs and admin screens in wasichai-ui, after the wasichai-learning redesign

Seventeen changes to `@wasichai/core`, `@wasichai/ui` and `@wasichai/testing`, each its own pull request,
from the limitations the wasichai-learning redesign measured on 1.6.0. Without the new options nothing changes, except
where a line says so. REST change: none.

- **Shell** (`AppShell`): the narrow drawer's close button carries `data-slot="nav-close"` and `Dialog`'s X
  `dialog-close` ([wasichai-ui#122](https://github.com/wasichai/wasichai-ui/issues/122)); a menu entry with no
  destination is a disabled link (`role="link"`, `aria-disabled`, `nav-item`)
  ([#131](https://github.com/wasichai/wasichai-ui/issues/131)); «Auditoría» has an icon
  ([#135](https://github.com/wasichai/wasichai-ui/issues/135)); a «Saltar al contenido» link is the first tab stop
  ([#132](https://github.com/wasichai/wasichai-ui/issues/132)); the open drawer is a modal dialog named «Menú»
  ([#133](https://github.com/wasichai/wasichai-ui/issues/133)); `appLogo` draws a logo before the name in the sidebar,
  the drawer and the login page ([#126](https://github.com/wasichai/wasichai-ui/issues/126)); `shellHome` hides or
  renames «Inicio» ([#138](https://github.com/wasichai/wasichai-ui/issues/138)); `shellChrome({ pathname, search })`
  returns `'compact'` for the narrow shell at every width ([#123](https://github.com/wasichai/wasichai-ui/issues/123)).
- **Start page**: `homeRoute` is also called when `GET /auth/me/permissions` fails, with no permissions and
  `{ permissionsFailed: true }`, where it used to fall back to the dashboard
  ([#136](https://github.com/wasichai/wasichai-ui/issues/136)).
- **Router**: `WasichaiApp` runs on `createBrowserRouter`, so a page can hold a navigation with `useBlocker`, and
  `renderWithProviders` on `createMemoryRouter` ([#128](https://github.com/wasichai/wasichai-ui/issues/128)). No
  existing test changed.
- **Components**: `PageHeader` pads 16px below `md`, wraps its actions and takes `breadcrumbs`, `children` and
  `containerClassName` ([#124](https://github.com/wasichai/wasichai-ui/issues/124)); `EmptyState` takes `description`
  and `headingLevel` ([#125](https://github.com/wasichai/wasichai-ui/issues/125)); `ReasonDialog` takes `label` and
  `maxLength`, and `reasonProblem` a limit ([#129](https://github.com/wasichai/wasichai-ui/issues/129));
  `ConfirmDialog` and `ReasonDialog` give focus back on close (`useReturnFocus`)
  ([#134](https://github.com/wasichai/wasichai-ui/issues/134)); `Alert` takes an `icon`
  ([#130](https://github.com/wasichai/wasichai-ui/issues/130)); `extendCn({ fontSizes })` teaches `cn` an app's text
  sizes ([#127](https://github.com/wasichai/wasichai-ui/issues/127)).
- **Admin screens**: a `403` on a screen's list shows «No tienes permiso para ver esto» without its forms, and another
  failure an error with a retry, never the empty list ([#139](https://github.com/wasichai/wasichai-ui/issues/139)).

## 2026-11-03 — The server fixes a value on a create

A `RecordValueProvider` bean returns values for a record being created, from the object, what the caller sent and who
calls ([wasichai#153](https://github.com/wasichai/wasichai/issues/153);
[ADR-077](adr/0077-the-server-fixes-a-value-on-a-create.md)). It runs before the guards and the field validation, on one
row and one audit entry, with `CREATE` alone, and the `POST` answers with the value. A key returned beats what the caller
sent and the default, and lands on a field nobody may write. A key that is no attribute of the object, or one two beans
return, fails the write. `createAll` asks once per record; `asPlatform` and an automation's `CREATE_RECORD` ask with a null
caller. Without a bean nothing changes. REST change: none. New tests: `RecordServiceValueProviderTest`,
`AutomationRunnerValueProviderTest`, `RecordValueProviderApiTest` and a case in `AutomationWriteRulesTest`.

## 2026-11-02 — The test database takes the connections of a whole suite

`WasichaiTestDatabase` starts its Testcontainers Postgres with `max_connections=400`. Every Spring context a suite
caches keeps its own R2DBC pool open (5 idle, up to 20), and with
[wasichai#149](https://github.com/wasichai/wasichai/pull/149) the core suite outgrew the default 100: the last context
to start, `WriteRulesApiTest`'s, failed in Flyway with a connection error. An external test database needs the same,
see [getting-started](development/getting-started.md#integration-tests). REST change: none.

## 2026-11-02 — The app picks the shell menu and the start page

Two optional `WasichaiConfig` functions in `@wasichai/core`, for an app that mounts all its screens as modules of one
`WasichaiApp` ([ADR-076](adr/0076-the-app-picks-the-shell-menu-and-the-start-page.md)). `shellNav(groups, { pathname,
permissions })` picks the sidebar groups `AppShell` offers, before each entry's `visible`
([wasichai-ui#119](https://github.com/wasichai/wasichai-ui/issues/119)). `homeRoute(permissions)` picks the route
key `/`, «Inicio» and `links.home()` lead to: `core:home` now mounts `HomePage`, which redirects there without
mounting the dashboard, shows the loading text while the permissions load and keeps the dashboard when they fail
([wasichai-ui#120](https://github.com/wasichai/wasichai-ui/issues/120)). Without them nothing changes. REST change:
none. New tests: `home.test.tsx` and cases in `AppShell.test.tsx`.

## 2026-11-01 — A read scope narrows by another object through a subquery

`RecordSubqueries.select(caller, object, select, where)` lets a `RecordReadScope` narrow by another object in the same
statement ([wasichai#147](https://github.com/wasichai/wasichai/issues/147);
[ADR-075](adr/0075-a-read-scope-subquery-over-another-object.md)). Core resolves the other object's table and columns
from metadata and applies what reading it as the same caller applies: organization, `READ` (none: no row),
`own_records_only` and its own read scopes; every value bound. `RecordSubquery.criterion(field)` gives the common
`<field> IN (...)`, and `ObjectDefinition.column(name)` a field's quoted column. A cycle of scopes through subqueries
throws `IllegalStateException`. REST change: none. New tests: `RecordSubqueriesTest`, `RecordSubqueryApiTest` and a
case in `WasichaiAutoConfigurationTest`.

## 2026-11-01 — Theme labels per language and shell menu hooks in wasichai-ui

In `@wasichai/core`, a `ThemeDefinition.label` is an i18n key or the text per language
(`{ es: 'Quipu oscuro', en: 'Quipu dark' }`), so an app theme no longer borrows a module's i18n
([wasichai-ui#115](https://github.com/wasichai/wasichai-ui/issues/115)); `themeLabel()` picks the current language, its
base, `config.languages[0]`, then any text. Of the two options in the issue this is the smaller one: a
`WasichaiConfig.i18n` waits for a second user. `AppShell`'s menu links carry `data-slot="nav-item"`, the group headings
`nav-group` and the theme `<select>` `theme-select`, so a theme sheet can shape them (ADR-035;
[wasichai-ui#116](https://github.com/wasichai/wasichai-ui/issues/116)). `light` and `dark` do not change. REST change:
none. New tests: cases in `themes.test.ts` and `AppShell.test.tsx`.

## 2026-11-01 — wasichai-files checks the sha256 of every download

A download of a `FILE` or `IMAGE` is checked against the size and sha256 taken at upload while it streams
([wasichai#144](https://github.com/wasichai/wasichai/issues/144);
[ADR-074](adr/0074-a-download-is-checked-against-the-stored-sha256.md), ADR-031 D53). The last buffer waits for the
check, so a file changed in the store is never served whole: a `500` when nothing was sent yet, a body short of its
`Content-Length` otherwise. The mismatch is logged, stamped on the new `stored_files.damaged_at` (`V3__damaged.sql`)
and written to the admin trail as `admin:stored-file`, source `files:integrity`. `wasichai.files.verify-on-download`
(default `true`) turns the check off. REST change: additive — the download carries `Repr-Digest: sha-256=:…:`
(RFC 9530); a damaged file, `200` before, now fails. New tests: `DigestCheckTest`, a case in `FilesApiTest`,
`FilesMigrationSqlTest` and `WasichaiFilesAutoConfigurationTest`.

## 2026-10-28 — Embabel 1.5.4 and Claude Haiku 5.5 by default

Embabel goes from `1.5.3` to `1.5.4`, whose Anthropic catalogue adds `claude-haiku-5-5`
([embabel-agent#2173](https://github.com/embabel/embabel-agent/pull/2173)), and `wasichai.agent.model` defaults to it
instead of `claude-haiku-4-5` ([ADR-073](adr/0073-claude-haiku-5-5-as-the-default-model.md)). REST change: none in
shape; `model` in `GET /api/agent/status` and in `usage` reads `claude-haiku-5-5` unless the app sets
`WASICHAI_AGENT_MODEL`. Tests updated: `EmbabelGateTest`, `AgentExtensionsTest`, `AgentApiTest`, `AgentEmbabelTest`,
`AgentOnlyApiTest`.

## 2026-10-26 — A public GeoServer url for the urls clients get

`wasichai.gis.geoserver.public-url` (`WASICHAI_GIS_GEOSERVER_PUBLIC_URL`), optional, is the base of the WMS/WFS/WMTS
urls `/api/gis/services` and `/api/gis/layers` answer with, so a browser asks a GeoServer it can reach — a relative
`/geoserver` sends tiles through the app's origin and its authentication
([wasichai#137](https://github.com/wasichai/wasichai/issues/137),
[wasichai-ui#89](https://github.com/wasichai/wasichai-ui/issues/89); ADR-031 D52). REST calls to GeoServer keep
`wasichai.gis.geoserver.url`. REST change: none when unset; set, only those urls change. In wasichai-ui,
`gisModule({ wmsAuth: true })` sends the session's token with the tiles of the app's origin, `MapView` takes
`transformRequest`, and `/gis/map?view=` applies the view's style and palette. New tests: cases in
`GeoServerUrlsTest` and `WasichaiGisAutoConfigurationTest`.

## 2026-10-25 — Attribute styles, map views and styled GeoServer layers

wasichai-gis colours a map by one attribute: categories (an `ENUM`, `BOOLEAN` or `TEXT`) or quantiles (an `INTEGER`
or `DECIMAL`), with the classes computed on the server from the tenant's rows
([wasichai#134](https://github.com/wasichai/wasichai/issues/134),
[wasichai-ui#86](https://github.com/wasichai/wasichai-ui/issues/86);
[ADR-072](adr/0072-attribute-styles-and-map-views.md), ADR-031 D51). A layer publish may carry `{style}` and is then
published with an SLD named after the layer; map views keep an object, one of its geometries and a style under a
name, in the new `map_views` table (`V2__map_views.sql`). REST change: additive — `POST
/api/gis/objects/{object}/style-classes`, `GET /api/gis/map-views`, CRUD on `/api/gis/objects/{object}/map-views`,
and an optional body on the publish routes; a publish without one behaves as before. In wasichai-ui, `@wasichai/gis`
`MapView` takes `featureStyle`, `useAttributeStyle` and `MapLegend` colour any map, the map page gains "Colour by",
classes, a legend, "Save as map view" and "Publish WMS with this style", and "Map views" is a page instead of a
placeholder. New tests: `AttributeStyleTest`, `GeoServerStylesTest` (unit) and `GisStyleApiTest` (integration), plus
the routes and table in `AllModulesWiringTest` and `SchemaParityTest`; in wasichai-ui `style.test.ts`,
`MapLegend.test.tsx`, `MapPage.test.tsx`, `MapViewsPage.test.tsx` and new cases in `MapView.test.tsx`.

## 2026-10-23 — Workflow labels per language

A workflow state and a transition may carry `labels`, a text per language tag beside `label`, which stays the fallback
([wasichai/wasichai-ui#69](https://github.com/wasichai/wasichai-ui/issues/69), W-08;
[ADR-070](adr/0070-per-language-workflow-labels-resolved-by-the-client.md)). `PUT …/workflow` refuses a key that is not
a language tag (`400`) and drops a blank text; the transition listing adds `labels` and `toLabels`, `{}` when there are
none. The definition is jsonb, so stored workflows read with empty maps and there is no migration. The agent's
`AgentTransition` carries the same two maps. REST change: additive, every field a client read keeps its value. New
tests: `WorkflowDefinitionJsonTest` (unit) and three cases in `WorkflowApiTest` (integration).
## 2026-10-23 — Dependabot pull requests merge themselves, except majors

A new workflow, `.github/workflows/dependabot-auto-merge.yml`, turns on auto-merge (squash) for every Dependabot pull
request whose update is not a semver major, read with `dependabot/fetch-metadata`. The merge waits for the branch's
required checks. A major stays open for a person to review. No code or REST change.
## 2026-10-20 — User, administrator and system manuals, in Spanish and English

`docs/manuals/` holds three manuals, each in Spanish and English, written in AsciiDoc and built to an HTML site and
six PDF books ([ADR-071](adr/0071-manuals-in-asciidoc-beside-the-markdown-reference.md)): working with records, views,
workflows, documents and maps; administering the model, users, roles, permissions, service accounts, the builders,
automation, GIS layers and the audit, with the API-only functions (org units, notifications, tenants) as curl
procedures; and the architecture, configuration of every `wasichai.*` property, data model, security, operation,
backup, restore, disaster recovery and troubleshooting. The 80 screenshots are taken by Playwright
(`yarn docs:screenshots`) from full-sample's new web on a synthetic demo database, the Distrito Demo, which
`yarn docs:db:seed` loads through the REST API and `docs:db:export` / `docs:db:restore` turn into a verified plain-SQL
copy with its manifest and integrity checks. `yarn docs:build` and `yarn docs:validate` build and check them; CI runs
both. No library or REST change. New tests: none; `docs:validate` checks references, images, language parity and
hygiene.

## 2026-10-20 — An optional Ant Design theme for wasichai-ui

wasichai-ui ships a second optional theme, `ant-design`, light only
([wasichai/wasichai-ui#64](https://github.com/wasichai/wasichai-ui/pull/64),
[ADR-069](adr/0069-an-optional-ant-design-theme-pair.md)). An app imports `@wasichai/ui/themes/ant-design.css` after
`theme.css` and lists `ANT_DESIGN_THEME` from `@wasichai/core` in `config.themes`. Its values are the Ant Design
spec's and antd 5.24's default tokens: the system font stack, 14px on 22px, 6/4/8px corners, white containers on a
`#f5f5f5` layout, `#d9d9d9` borders, `#f0f0f0` splits and the `#001529` sider as the shell. Its partials paint
`Button`, the fields, `Card`, `Badge` (as antd's Tag), `Table`, `Tabs`, `Alert` and `NavTree` (as antd's inline Menu)
through ADR-035's `data-slot` hooks. antd colours that miss AA as text take the nearest palette step that holds it:
brand `#1668dc`, danger `#cf1322`, success `#237804`, warning `#874d00`; the focus ring is the brand. The dark half,
`ant-design-dark` from antd's dark algorithm, follows in the same sheet, with an app pairing the two through
`systemThemes`. No REST change, no ADR-031 entry: the theme is opt-in.

## 2026-10-15 — A related table with an empty cell no longer fails the issue

Issuing a document whose template draws a `relatedTable` failed with `InvalidNullException` as soon as one related
record had an empty field, and the issue rolled back ([#112](https://github.com/wasichai/wasichai/issues/112)). The
snapshot is read back right after its insert, and jackson-module-kotlin 3's strict null checks (on by default) put
`contentNulls=FAIL` on `RelatedSnapshot.rows`. Jackson handed that down to each row's map, so a null cell failed. `rows`
is now `List<Map<String, Any?>?>`, which turns the check off. Empty cells are frozen as null. No REST change. New
tests: `DocumentSnapshotJsonTest` (unit) and a case in `DocumentApiTest` (integration).

## 2026-10-15 — Files from a background job: the platform stages, attaches and opens them

SGSPE's report job runs inside `asPlatform` and could not keep its drafts in `FILE` fields, nor read the photos people
attached ([#111](https://github.com/wasichai/wasichai/issues/111)). Now it can
([ADR-068](adr/0068-the-platform-stages-attaches-and-opens-files-within-its-own-run.md)). Core: each `asPlatform`
block is a `PlatformRun` (organization plus a fresh id), read with `PlatformRun.current()`. Files: `FileService.stage`
and `open` work inside a block, with no user. A staged file records its run in `stored_files.platform_run` (migration
`V2__platform_run.sql`, never both an uploader and a run). `StoredFileGuard` lets a write with no user attach only what
its own run staged, for that object and field. Automations, other runs, people and other organizations are still
refused. `StoredFileGuard` takes a defaulted run reader, and `StoredFile` a defaulted `platformRun`. No REST change.
New tests: `PlatformFilesTest` (integration), plus cases in `StoredFileGuardTest`, `RecordServicePlatformTest` and
`FilesMigrationSqlTest`.

## 2026-10-11 — Workflows, automations, rules, relationships and file fields cached with the definitions

After 1.1.0, SGSPE's create with three links still cost 81 statements, 31 of them reads of the model outside the
definition cache ([#108](https://github.com/wasichai/wasichai/issues/108)). They now answer from it
([ADR-067](adr/0067-the-rest-of-the-model-a-request-reads-is-cached.md)): `ObjectDefinitionCache.value` keeps any other
value read from the model under its reader's key, null included, and `MetadataChanges.cached` and
`MetadataChanges.setupChanging` are the ways in and out. Core: `RelatedRecordService` finds objects through
`loadDefinition` and relationships by name through the cache; `RelationTargets` reads the target's definition through
it. Modules: `WorkflowRepository.forObject` (record paths; admin writes still read the database),
`AutomationRepository.findEnabledByObject`, `NotificationRuleRepository.enabledByObject` and
`StoredFileRepository.fileFieldNames(organization, object)`; their writes drop the organization like a model change.
Another node sees a workflow, automation or rule changed within `wasichai.metadata.cache.ttl` (ADR-031 D50). Constructor
changes: `RelatedRecordService`, `RelationTargets` and the four repositories take a defaulted `MetadataChanges`;
`WorkflowRepository.delete` and `AutomationRepository.delete` take the organization. New tests: in
`ObjectDefinitionCacheTest` and `MetadataChangesTest`, and the integration test `ModelLookupCacheApiTest`.

## 2026-10-11 — Definitions cached, the caller's roles read once per object and request

SGSPE's lists cost a caller who is not `ADMIN` four statements more than `ADMIN`, and a create with three links 188
statements, most of them the same definition and role reads again for every operation
([#105](https://github.com/wasichai/wasichai/issues/105)). Core now caches object definitions per node
([ADR-066](adr/0066-cached-definitions-and-one-access-read-per-request.md)): `MetadataService.loadDefinition` and
`loadDefinitionById` answer from an `ObjectDefinitionCache` for `wasichai.metadata.cache.ttl` (default `5s`, `0s` reads
every time), never cache a missing object, and every write to objects, fields or relationships (and a tenant's
deletion) drops the organization's definitions at once and again when its transaction ends; a transaction that changed
the model reads its own and caches none. Another node sees a change within the ttl (ADR-031 D49). A new port,
`MetadataChangeListener`, is told after each committed change. What a caller's roles say about an object (the actions
allowed, the owner rule, the restricted fields) is one statement, `RoleQueries.objectAccess`, remembered for the
request by a new `RequestMemoWebFilter`; `hasPermission` on an object, `AccessPolicy.fieldAccess`, `ownRecordsOnly` and
`ownerFilter` answer from it, and a role or permission write clears the memo of its request. So a list by a caller who
is not `ADMIN` costs `ADMIN`'s statements plus one, and N operations on one object in a request read its definition
and its access once. No REST change, no migration. Constructor changes: `AccessPolicy` takes `RoleQueries` (the old
constructor stays); `MetadataService`, `RelationshipService` and `OrganizationService` take a defaulted
`MetadataChanges`. New tests: `ObjectDefinitionCacheTest`, `MetadataChangesTest`, `RequestMemoTest`,
`RoleQueriesMemoTest` and the integration test `MetadataCacheApiTest` (statements counted on the driver). Docs:
[core.md](modules/core.md#what-a-request-reads-of-the-model-and-the-roles), [build-your-app.md](guides/build-your-app.md).

## 2026-10-10 — v1.0.0 released

release-please tagged `v1.0.0` and `publish.yml` publishes the libraries to GitHub Packages. The `"release-as": "1.0.0"`
pin is gone, so the next version follows the commits.

## 2026-10-10 — Release 1.0.0 prepared

`release-please-config.json` pins `"release-as": "1.0.0"`, so the next release PR bumps `gradle.properties` and
`CHANGELOG.md` to 1.0.0 whatever the commits say; merging it tags `v1.0.0` and `publish.yml` publishes the twenty-four
libraries. The README's BOM snippet points at 1.0.0. The pin goes away in the commit after the release, so later
versions follow the commits again (as after v0.1.0). The npm packages keep their own version line (ADR-032).

## 2026-10-10 — Read masks: a file's name hidden per record and per caller

A `FILE` value's descriptor (`{id, name, contentType, size, sha256}`) reached every caller who could read the field, in
the record, the list, related records and the history, and SGSPE's classified evidence often carries a person's name
or id number in its original file name ([#90](https://github.com/wasichai/wasichai/issues/90)). Core gains a
**`RecordReadMask` SPI** ([ADR-065](adr/0065-a-read-mask-rewrites-what-a-caller-reads-of-a-record.md)):
`suspend fun mask(caller, definition, stored, attributes)` answers the attributes the caller gets of one record,
decided on the record as stored (every field, so on a classification the caller cannot read); a key added is dropped,
so a mask never hands out a field the field permissions hide. Every bean runs in `@Order` through one non-replaceable
`RecordReadMasks`, for a person or a service account (`ADMIN` included, the platform and automations never), wherever a
record's `attributes` leave core: `RecordService` get, list and `rows` (so GIS features and the agent's tools), the
answers of create, update and patch (so the files upload's answer and an `Idempotency-Key` replay), related records,
the workflow transition's answer, and each `before` and `after` of a record's history and `/api/audit`, masked on that
state through a new audit port, `AuditStateMask`. A projected read of an object a mask `appliesTo` pays one more query,
by ids, for the stored records; a whole read, a write and an audit state already hold them. wasichai-files adds the
issue's **`FileDescriptorReadPolicy`** (`suspend fun descriptor(read: FileRead): Map<String, Any?>`, `FileRead` = caller,
definition, field, stored record, descriptor) and turns every policy bean into one mask, `FileDescriptorReadPolicies`:
each `FILE` or `IMAGE` value goes through the policies in `@Order`, `id` always kept first and as stored. The staged
upload's `201` goes through them with `record` null (new `FileService.stageAsRead`), and the download's
`Content-Disposition` names the file with the `name` the caller reads, `file` when none (`FileDownload.fileName`). With
no mask and no policy every answer, query and file name is what it was, so there is no ADR-031 entry, no route,
property or migration. Constructor changes, each a new defaulted argument: `RecordService` (`masks`, before
`transactions`), `RelatedRecordService`, `AuditQueryService`, `WorkflowService` and `FileService`. Not reached:
GeoServer layers, wasichai-documents and notification texts, which render as the platform. New tests:
`RecordReadMasksTest`, `RecordServiceReadMaskTest`, `AuditQueryServiceMaskTest`, `FileDescriptorReadPoliciesTest` and
the integration test `FileDescriptorReadPolicyApiTest` (a reader without the right, who cannot read the classification
either, never receives the original name from the record, the list, related records, history, `/api/audit`, the
download or their own upload's answer, and a public record keeps its name; `ADMIN` reads it everywhere). Docs:
[build-your-app.md](guides/build-your-app.md#hide-part-of-a-value-file-names-on-classified-records),
[core.md](modules/core.md), [files.md](modules/files.md#who-reads-what-of-a-file), [rest.md](api/rest.md) "Read mask"
and "Files".
## 2026-10-10 — A field's time zone in any case, or a fixed UTC offset

A `DATETIME` field's `timeZone` was accepted only as one of `ZoneId.getAvailableZoneIds()`, case-sensitive and regions
only, so `america/lima` and `-05:00` were a `400` ([#99](https://github.com/wasichai/wasichai/issues/99)). Now a region
name matches in any case and is stored and answered canonical (`america/lima` → `America/Lima`), and a fixed offset
`±HH`, `±HHMM` or `±HH:MM` (within ±18:00) is accepted and stored and answered as `±HH:MM` (`-0500` → `-05:00`; `Z`,
`-00:00` → `+00:00`). Still a `400` on `timeZone`: a typo, `GMT+5`/`UTC-5`, seconds (`+05:00:30`), `+5`, `+19:00`. No
migration: stored zones are already canonical region names. `FieldTimeZones` only; no route, property or column changes.
[ADR-064](adr/0064-field-time-zone-in-any-case-or-a-fixed-offset.md) amends ADR-063 and ADR-031 D48. Tests:
`FieldTimeZonesTest` (canonical spelling for any case, offsets normalized, the refused forms) and
`FieldTimeZoneApiTest` (`-0500` on create answered `-05:00`, `america/lima` and `+05:00` on update, `GMT+5` and
`+05:00:30` a `400` on `timeZone`).

## 2026-10-10 — A DATETIME field may name its time zone

A `DATETIME` field stores an instant, but nothing said whose wall clock it belongs to, so a client guessed (the
browser's zone, then wasichai-ui's app-wide `config.timeZone`), which fails an object that mixes zones
([#91](https://github.com/wasichai/wasichai/issues/91)). A field now takes an optional `timeZone`, an IANA name such
as `America/Lima`, on `POST /api/metadata/objects/{object}/fields`, `PUT …/fields/{field}` and in an object's
`fields` on create. Only a `DATETIME` field takes one: any other type, or a name outside `ZoneId.getAvailableZoneIds()`
(a typo, a fixed offset such as `+05:00`, the wrong case), is a `400` naming `timeZone`. Blank is none; on `PUT` left
out keeps it and blank clears it. A field answers `timeZone` only when it has one, like `indexed`, so a model without
zones reads as before. The value stays an instant in UTC and nothing converts; changing the zone moves no data. The
zone is in the field's audit snapshot and joins the core field keys a module type cannot claim. New core migration
`V18__field_time_zone.sql` (`custom_fields.time_zone`, nullable text, checked by `FieldTimeZones` in the service, not
the database). ADR-031 D48, [ADR-063](adr/0063-a-datetime-field-may-name-its-time-zone.md). Notification rules in the
field's zone and an organization-level default zone are left for later. New tests: `FieldTimeZonesTest` (kept and
trimmed, blank is none, refused on `TEXT` and `DATE`, refused for an unknown name, an offset and the wrong case),
`MetadataJsonTest` (written when set), the integration test `FieldTimeZoneApiTest` (set on create and read back,
absent when unset, set, kept, changed and cleared on update, `400` on `timeZone` for a `TEXT` field and for
`America/Limaa` on create and update with nothing stored, a record's instant answered as sent) and `SchemaParityTest`
(the new column and the shifted gis and files columns).

## 2026-10-08 — RecordService.createAll: a batch create that looks things up once

`RecordService.create` pays a fixed set of round trips per record (definition, permission and field access, workflow
state) and, since D29 and D30, an `objects.findById` plus an `id = ANY` lookup per target object of each record, so a
caller writing many records of one object paid it all again for each: srtm-backend's arbitrios determination, 48
`cuota_arbitrio` per predio with four `RELATION` fields, measured 17.7 statements per record on 0.3.2 against 11.7 on
0.2.0, 8 of them the relation checks ([#77](https://github.com/wasichai/wasichai/issues/77)). New in process:
`RecordService.createAll(objectName, requests: List<RecordRequest>, reason = null): List<RecordResponse>`. It resolves
the caller, loads the definition, checks the permission and the disabled flag, reads the field access and the workflow
state **once per batch**, and looks the `RELATION` targets up once per target object over the distinct ids of the whole
batch (after defaults, in the caller's read scope as D30 has it). Per record, as `create`: the unwritable and required
checks, defaults, the write guards (`appendOnly`, `requiresReason`, the `RELATION` check answered from the batch's
lookups, the app's guards), insert, audit row, listeners and the readable projection. Answers come in request order,
each what `create` would answer. Errors are `create`'s, record by record in request order: the checks that need no
database run up front but a failure is thrown only when the loop reaches its record, so the batch throws the first error
the `create` loop would, a missing or unreadable target D29's "Invalid value for '<field>'" on the field. One
transaction: the caller's when there is one (ADR-038), else its own, the same "join or open" as `IdempotencyKeys.once`;
the first failure, a guard's or a listener's included, stores, audits and announces nothing of the batch. No REST route,
so an `apiOnly` object takes it, and no `Idempotency-Key` variant. A per-transaction cache (the issue's option 2) is not
done: it needs invalidation rules on every write path and has no user the batch does not serve (rule 10). `create` and
`createAll` share their steps as private helpers. `RecordService` takes `transactions: () -> TransactionalOperator` as
its new last constructor argument (the auto-configuration passes the `ReactiveTransactionManager` lazily, as for
`IdempotencyKeys`). New internal pieces: `RelationTargets.Checked` (a batch's lookups, refused by `rejectMissing` for
any other reader) and `RelationTargets.check`, and a `RecordWriteGuards` overload that takes it; the public
`beforeWrite(definition, change, reader)` is unchanged. No route, property or migration. Nothing changes for `create` or
over REST, so no ADR-031 entry ([ADR-062](adr/0062-batch-record-creation.md), refines ADR-038). Measured on the issue's
case by `RecordBatchCreateApiTest`: 2.21 statements per record for `ADMIN` against 12.00 for a `create` loop, 2.25
against 14.00 for a scoped reader, the `id = ANY` lookups 4 per batch instead of 192. New tests:
`RecordServiceBatchTest` (definition, permission and field access once for N records; one `existing` per target object
with the distinct ids for 48 records and four fields; a missing target fails with `create`'s error and nothing after it
is inserted; the first failing record in order wins; no lookup past it; a lookup that throws is left to the record's own
guard; request order; the empty list asks nothing; the reader mismatch; an id the batch did not look up is still looked
up; a target it found missing is read again, so one an earlier record's listener wrote passes) and the integration test
`RecordBatchCreateApiTest`, which counts SQL statements through a wrapped `ConnectionFactory` (at most 10 per record for
`ADMIN`, fewer than the `create` loop; one relation lookup per target object per batch for a scoped reader), refuses a
missing and an unreadable target with `create`'s error and nothing stored or audited, and rolls the batch back with the
caller's transaction, and runs inside `asPlatform`. Docs: [core.md](modules/core.md#many-records-of-one-object),
[build-your-app.md](guides/build-your-app.md) "Write several records atomically".

## 2026-10-08 — FILE and IMAGE fields: the files module

Apps that keep evidence (photos, scanned forms, signed PDFs) built their own store, endpoints, permission checks and
history next to the platform's ([#54](https://github.com/wasichai/wasichai/issues/54)). New optional module
`wasichai-files`, starter `wasichai-spring-boot-starter-files`, switch `wasichai.files.enabled`
([ADR-061](adr/0061-file-and-image-fields-with-a-storage-spi.md), ADR-031 D47). The field types `FILE` and `IMAGE`
(`FileFieldType`, ADR-025) keep a `uuid` naming a `stored_files` row and read, in records and in the audit trail, as
`{id, name, contentType, size, sha256}` through the SQL function `stored_file_descriptor`; settings `maxBytes` and
`contentTypes` (`IMAGE` defaults to PNG, JPEG, WebP). Bytes go to a `FileStore` SPI: `LocalFileStore`
(`wasichai.files.local.path`) or `S3FileStore` (`wasichai.files.store=s3`, `wasichai.files.s3.*`, AWS SDK v2 async
client, only when the app adds `software.amazon.awssdk:s3`), keys `<organization id>/<file id>`. Routes `POST` and
`GET /api/objects/{object}/records/{id}/files/{field}` and `POST /api/objects/{object}/files/{field}` (staged upload
for creates and append-only objects): an upload is written through the new `RecordService.patchViaApi`, so every
record rule, the audit row and the listeners apply, and a refused one leaves nothing stored; a download reads the
record through `RecordService.get`; `IMAGE` inline, everything else an attachment, always `nosniff`. Sizes are capped
while reading (`wasichai.files.max-bytes`, default `10MB`) and types sniffed from magic numbers (`ContentSniffer`).
`StoredFileGuard` (a `RecordWriteGuard`) lets a write attach only its writer's own recent upload. `StoredFileCleanup`
(`wasichai.files.cleanup.interval` `1h`, `.delay` `24h`, `ClusterLock` `wasichai.files.cleanup`) deletes files no
record names: replaced, cleared, of deleted records, fields, objects or tenants, never attached. Migration
`db/wasichai/files/V1__files.sql` (`stored_files`, `custom_fields.file_max_bytes`/`file_content_types`, the function),
and the callback `afterMigrate__file_types.sql`, which appends `FILE` and `IMAGE` to core's type check on every start;
the module migrates after the others (`MODULE_ORDER + 1`). The module joins the BOM, the publication guard, the full
test app (with its schema-parity deviations), the module route matrix and a `filesOnly` slice. New tests:
`ContentSnifferTest`, `FileFieldTypeTest`, `LocalFileStoreTest`, `StoredFileGuardTest`, `FilesMigrationSqlTest`,
`WasichaiFilesAutoConfigurationTest`, and the integration tests `FilesApiTest` (every acceptance item on the local
store), `S3FilesApiTest` (s3mock container) and `FilesOnlyApiTest`. Docs: [files.md](modules/files.md),
[rest.md](api/rest.md#files), [metadata-model.md](domain/metadata-model.md),
[build-your-app.md](guides/build-your-app.md).

## 2026-10-08 — Notifications go out by email, people choose which kinds, and an automation can notify

`wasichai-notifications` (ADR-046) kept everything in the app: no email, no choice of what reaches a person outside
it, and no automation action to notify ([#57](https://github.com/wasichai/wasichai/issues/57)). The inbox, audiences,
producers, purge and loop the issue asked for already existed; this adds the rest
([ADR-060](adr/0060-delivery-channels-and-automation-notify.md), ADR-031 D46). **Delivery channels**: the SPI
`DeliveryChannel` (`name`, `deliver(DeliveryMessage, DeliveryRecipient)`), the inbox being always on and no channel.
News (a notification created, reopened or whose kind changed) is fanned out, in the writer's transaction, to the
enabled people of the tenant its audience reaches then, through new core port methods (`UserDirectory.enabledIds`,
`RoleDirectory.holderIds`, `OrgUnitDirectory.memberIdsWithin`), as one `PENDING` row per person and channel in the
module's new table `notification_deliveries` (`V2__deliveries.sql`); `NotificationRepository` tells `Deliveries` at
those points, so every producer gets it. A loop item, `deliveries` (every `delivery-interval`, 1 minute, once per
cluster under `ClusterLock`), sends at most `delivery-batch` (100) due rows per organization: `SENT`; `SKIPPED` when
the notification ended or the person was disabled; on a failure retried after `delivery-backoff` (1 minute) doubled
each time, `FAILED` with `last_error` after `delivery-max-attempts` (5). The write never waits on a channel. A message
carries no `RECORD` link. **Email**: `EmailChannel` over Spring Mail (`compileOnly`; the app adds
`spring-boot-starter-mail`), declared by `WasichaiNotificationsEmailAutoConfiguration` only with
`wasichai.notifications.email.enabled=true` and a `MailSender`; `email.from` is then required, `email.subject-prefix`
optional. **Preferences**: `GET/PUT /api/auth/me/notification-preferences` (ADR-034's map; every kind by default;
`[]` stops a channel), stored in the module's `notification_preferences`. **`NOTIFY`**: a new automation action
(`to`, `title`, `body`, `kind` `INFO` or `WARNING`, `{{field}}` templates), through automation's new port
`AutomationNotifier` (fallback `NoAutomationNotifier`: refused when saved), implemented by the module's
`AutomationNotifierAdapter` (`WasichaiNotificationsAutomationAutoConfiguration`, `compileOnly` on automation, as
documents does): source `automation:<name>`, keyed `<recordId>.<n>`, linking to the record. `automation:` and the loop
key `deliveries` are now reserved. Retention was already there (ADR-046's daily purge; deliveries go with their
notification). With no channel nothing is fanned out or scheduled and every answer is as before. New tests:
`DeliveriesTest` (PENDING to SENT once, a failing SMTP server retried with backoff then FAILED and never failing the
write, a rollback takes the rows, fan-out by role, unit subtree and everyone to enabled people of the tenant only,
news again sent again and an edit not, scheduled and ended notifications, a disabled person, two replicas sending once,
preferences over REST), `AutomationNotifyTest` (STATE_ENTERED to a record's user and a role, validation, nobody
left), `DeliveryChannelsWiringTest`, `DeliveriesMigrationSqlTest`, `NoAutomationNotifierTest`, cases in
`OrgUnitDirectoryTest`, `WasichaiNotificationsAutoConfigurationTest`, `WasichaiAutomationAutoConfigurationTest`,
`NotificationValidationTest`, `NotificationLoopTest`, `NotificationsOnlyApiTest`, `AutomationOnlyApiTest`,
`AutomationApiTest` (a real transition), and the new routes and tables in `ModuleRoutes`, `AllModulesWiringTest`,
`ModuleBoundariesTest` and `SchemaParityTest`. Docs: [notifications.md](modules/notifications.md#email-and-delivery-channels),
[automation.md](modules/automation.md), [rest.md](api/rest.md) "Automations" and "Preferences".

## 2026-10-08 — Token revocation, sign-in attempt limits and a password policy

Tokens lived until `exp` whatever an administrator did, nothing counted failed sign-ins, and the one password rule was
8 characters ([#55](https://github.com/wasichai/wasichai/issues/55)). Three additive parts, all off or neutral by
default and recommended before production. **Revocation** (`wasichai.security.jwt.revocation`, default `false`;
`wasichai.security.jwt.revocation-cache`, default `5s`): core `V17__tokens_valid_after.sql` adds
`users.tokens_valid_after`, moved to the next whole second (app clock) when an administrator disables a user, sets
their password or roles, or disables, re-roles or rotates a service account, and by the new `POST /api/auth/logout`
(`204`, always there, the caller's own tokens); deleting removes the row. `RevocationCheckingJwtDecoder` then refuses a
token whose `iat` is before the marker (`401`), reading it through a per-user cache (the change's own node knows at
once; others within the cache window). A sign-in in the second of a change gets `iat` = the marker, so it works at
once. Every token now carries a `jti`. **Attempt limits** (`wasichai.security.login.enabled`, default `false`;
`max-attempts` 5 per email and client address and per client id, `account-max-attempts` 20 per email, `window` 15m):
`LoginThrottle` counts before checking and answers `429` with `Retry-After` past a limit, the right password included,
alike for known and unknown emails; the address is the request's remote address (Spring's forwarded-header handling,
never a raw `X-Forwarded-For`); counts live in the new `LoginAttemptStore` SPI, in memory by default.
`RetryLaterException` takes a status. **Password policy**: the `PasswordPolicy` SPI and its default
`ConfiguredPasswordPolicy` (`wasichai.security.password.min-length`, `require-uppercase`, `require-lowercase`,
`require-digit`, `require-symbol`, `not-equal-email`) judge user create, password change and provisioning, a `400`
with one entry per broken rule; unconfigured it answers exactly as before. New constructor arguments on `AuthService`,
`ServiceAccountTokenService`, `AdminService`, `ServiceAccountService` and `OrganizationService`
([ADR-059](adr/0059-token-revocation-login-limits-and-password-policy.md), ADR-031 D44; the column is a known
schema-parity deviation). New tests: `LoginThrottleTest`, `PasswordPolicyTest`, a case in `JwtServiceTest`, three in
`WasichaiAutoConfigurationTest`, and the integration tests `TokenRevocationApiTest` (disable, password, roles, delete,
logout, the cache window, service accounts), `LoginThrottleApiTest`, `PasswordPolicyApiTest` and
`AuthDefaultsApiTest` (nothing set: as before). Docs: [authentication.md](security/authentication.md),
[rest.md](api/rest.md) "Auth", [core.md](modules/core.md), [build-your-app.md](guides/build-your-app.md).

## 2026-10-08 — The app shapes what the assistant sends out, per caller, and hears about every run

The assistant read only what its user may read (ADR-014), but handed each tool result to the model as it was, was on
or off for the whole deployment, and said nothing about what a question cost, so an app could not pseudonymize what
leaves, enable it per organization or log every interaction with its tokens
([#59](https://github.com/wasichai/wasichai/issues/59)). `wasichai-agent` now defines four beans, each with a no-op
default ([ADR-056](adr/0056-what-reaches-the-model-is-the-apps-to-shape.md), amends ADR-014; ADR-031 D43):
`AgentResultFilter` (every bean, in `@Order`, on each tool's JSON for the model and on the step's `summary`, run as
the caller inside the run's bridge), `AgentAnswerFilter` (on the final text, to restore a reversible pseudonym),
`AgentAccessPolicy` (`Allowed` or `Denied(reason)`, default `ALLOW_ALL`: a denied caller's `GET /api/agent/status`
says `enabled: false` and `POST /api/agent/ask` is a `403` with the reason, before the run) and `AgentRunListener`
(once per question that reached the run: answer, truncated run or failure, with `AgentUsage(model, inputTokens,
outputTokens)` summed over the `LlmInvocation`s Embabel recorded on the run's process, `null` when none). A filter
that throws fails the run closed: the result is not sent, Embabel's tool loop is asked to stop before its next model
call (`terminateAction`), every later tool call and retried action stops (`AgentRun.requireOpen`), and `ask` answers
with the filter's own `WasichaiException` or `AgentFilterException` (`500`, "nothing was sent"). A listener that
throws fails the request. `AgentAnswer` and the `ask` response gain `usage`, left out when null, so with no beans
and a model that reports no tokens the JSON is unchanged; a real provider's answers now carry it. In code:
`AgentExtensions.kt`, `AgentRun` takes the caller's `AuthenticatedUser` and the filters and holds the process and
the first failure, `AgentService` takes the policy, filters and listeners (the auto-configuration passes every bean
in order) and `status()` is now `suspend`, `WasichaiAgent` attaches the process to the run. No route, property or
migration. New tests: `AgentExtensionsTest` (Embabel's in-memory platform with a recording scripted model: the model
gets the pseudonym, never the value; summaries filtered; answer restored; filters in order and as the caller; a
throwing filter fails closed and the model is called once; a filter's own refusal keeps its status; a denied caller
sees `enabled: false` and is refused with the model never called; one listener call with usage for an answer, a
truncated run and a model failure; a throwing listener fails the request; with nothing declared the response has
only `answer`, `steps`, `truncated`), cases in `WasichaiAgentAutoConfigurationTest`, the integration test
`AgentAccessPolicyApiTest` (status, `403` with the reason, the model never hears it) and a case in `AgentEmbabelTest`
(no `usage` key over HTTP). Docs: [agent.md](modules/agent.md#extension-points), [rest.md](api/rest.md) "AI
assistant", [build-your-app.md](guides/build-your-app.md) "The AI assistant and what it sends out".

## 2026-10-08 — A record create takes an Idempotency-Key

`POST /api/objects/{object}/records` was not idempotent: a client that timed out or got a `5xx` and sent the create
again got a second record, which the append-only trail then keeps for good
([#63](https://github.com/wasichai/wasichai/issues/63)). The create now takes an optional `Idempotency-Key` header (1
to 128 printable ASCII characters, a `400` on the header otherwise), kept per organization and caller (a person, a
service account, or the platform in process). The first request is processed as before and its `201` and JSON body are
stored with the key in the new core table `idempotency_keys` (`V16__idempotency_keys.sql`), in the record's own
transaction, and answered from those bytes. The same key with the same method, path and body (keys sorted, so order and
spacing do not count) answers the stored status and body again with `Idempotent-Replayed: true` and the stored record's
`ETag`, and writes, audits and announces nothing; with another body or object it is a `422` naming the header; while
the first is still running, a `409` with `Retry-After: 1`. The in-flight marker is a transaction advisory lock taken
without waiting, so a request never holds a connection waiting for another and a crash leaves no key behind; a row
means committed, and the issue's `status` column is left out. A failed request stores nothing, so the key can be retried
with a corrected body; with a key, a listener that fails after the write rolls the record back too. Keys live
`wasichai.idempotency.ttl` (default `24h`; an expired key never replays) and `IdempotencyKeyPurge` deletes them every
`wasichai.idempotency.purge-interval` (default `1h`, `0s` off) on one replica under `ClusterLock`. In process:
`RecordService.create(objectName, request, reason, idempotencyKey)`, an overload; a replay returns the record as its
stored JSON holds it. New in code: `IdempotencyKeys`, `IdempotencyKeyPurge`, `WasichaiIdempotencyProperties`, and in
`common` `RetryLaterException` (a `409` with `Retry-After`) and `UnprocessableContentException` (`422`). The keyed
create is its own handler method (`headers = "Idempotency-Key"`), so a request without the header runs exactly the
code it ran before. CORS exposes `Idempotent-Replayed` and `Retry-After`. `RecordService` takes `IdempotencyKeys` as
its last constructor argument. `POST /api/organizations` and links are a follow-up
([ADR-058](adr/0058-idempotency-key-on-record-creation.md), ADR-031 D45; the table is a known schema-parity
deviation). New tests: `IdempotencyKeysTest`, two cases in `WasichaiAutoConfigurationTest` (beans, CORS headers, the ttl
property) and the integration test `RecordIdempotencyApiTest` (replay, one audit row and one listener call, `422`, two
callers, concurrent senders, in flight `409`, a failed request retried, a failing listener, malformed keys, no header,
expiry with and without the purge, in process and in the caller's transaction). Docs: [rest.md](api/rest.md) "Retrying
a create", [core.md](modules/core.md).

## 2026-10-08 — The security floors reach apps that import only the BOM

The floors over the Spring Boot BOM (below) sit in `wasichai.spring-module`, so a Gradle app gets them through the
modules' published metadata, but a Maven app that imports `wasichai-bom` did not: Maven never inherits a dependency's
`dependencyManagement`, only an imported BOM's. `wasichai-bom` now imports the Jackson 2 (`2.21.7`) and Jackson 3
(`3.1.7`) BOMs ahead of Boot's, since in Maven the first import that manages an artifact wins, and constrains
`com.ongres.scram` to `3.3`, from the same catalog entries, so each floor still goes in one place once Boot catches
up. No behaviour change, no new artifact.

## 2026-10-08 — Security floors over the Spring Boot BOM

Clears the open Dependabot alerts. Spring Boot 4.1.1, the newest release, still manages vulnerable patch versions, so
`gradle/libs.versions.toml` gains floors the convention plugins apply: `wasichai.spring-module` imports the Jackson 2
(`2.21.7`) and Jackson 3 (`3.1.7`) BOMs next to Boot's and constrains `com.ongres.scram` (pgjdbc and r2dbc-postgresql)
to `3.3`, all as `api` so apps on the modules get them too; `wasichai.kotlin-library` lifts the `ktlint*` tool
classpath from logback `1.3.15` to `1.5.38`; build-logic constrains its buildscript classpath so `kotlin-dsl` uses
kotlin-gradle-plugin `2.4.20` instead of Gradle's embedded `2.4.10`. Fixed: jackson-core ReDoS in `NumberInput` and
unbounded `_reportInvalidToken`; jackson-databind `Duration`/`XMLGregorianCalendar` parse DoS, forward-reference
completion, unknown type ID retention, `Comparable` base type, `Path` scheme allowlist; SCRAM channel-binding
downgrade; four logback-core advisories; Kotlin build cache deserialization. Each floor goes once Boot manages a
version at least as new.

## 2026-10-08 — Background work finds the tenants through a tenant directory

A job that runs per tenant had no supported way to find the tenants: there is no REST list on purpose, and the only
iteration was internal (`CustomObjectRepository.findAllOrganizations()`, which an app called anyway, and
`OrganizationRepository.ids()`) ([#62](https://github.com/wasichai/wasichai/issues/62)). Core now declares
`TenantDirectory` (`wasichai.core.platform`, bean `tenantDirectory`, `@ConditionalOnMissingBean`):
`organizations()` and `organizationsWithObject(name)` answer `TenantRef(id, slug)` lists ordered by id, read by
`DatabaseTenantDirectory` from `organizations` and `custom_objects`. Like `asPlatform`, both throw
`IllegalStateException` inside a request, with a token or anonymous; the check moved from `PlatformCaller` to one
internal `platform.Background` that both use. `RecordService.forEachOrganization(objectName = null, source =
"platform") { organizationId -> }` runs a block per tenant inside `asPlatform`, logs one tenant's failure and goes on,
and refuses a request before asking the directory. `DeclaredIndexReconciler` and the notifications loop walk the
directory; `OrganizationRepository.ids()` is gone and `findAllOrganizations()` is deprecated. `RecordService` takes the
directory as its last constructor argument. No REST change, no migration
([ADR-057](adr/0057-background-work-finds-the-tenants-through-a-tenant-directory.md), follows up ADR-039). New tests:
`TenantDirectoryTest`, five `forEachOrganization` cases in `RecordServicePlatformTest`, `TenantDirectoryBoundaryTest`
(no controller of core or a module takes the directory) and the integration test `TenantDirectoryApiTest`; the
`OrganizationRepository.ids()` case left `OrgUnitDirectoryTest`. Docs: [core.md](modules/core.md),
[notifications.md](modules/notifications.md), [build-your-app.md](guides/build-your-app.md) "Background work".

## 2026-10-08 — A self-relationship is read from either end

A relationship may join an object to itself (a parent unit, a previous version, a duplicate-of), but the related read
and the object's relationship list decided the end from the object alone, which is both, so a parent's children or the
sources linked to a record could not be read through the relationship
([#61](https://github.com/wasichai/wasichai/issues/61)). `GET /api/objects/{object}/records/{id}/related/{relationship}`
now takes `direction=forward|inverse`: `forward`, the default, is exactly the walk the read made before (from the source
end, but for `ONE_TO_MANY` from the target end, which holds the key: the record's parent); `inverse` walks the other end
(the records whose relation field points at this one, the `ONE_TO_MANY` children, or for `MANY_TO_MANY` the join
table's `source_id` side), with paging, `count=false` and `after=` and the same permissions, field permissions,
own-records-only and read scope. `inverse` on a relationship between two objects, or any other value, is a `400` naming
`direction`. `GET /api/objects/{object}/relationships` lists a self-relationship twice, forward then inverse, each
entry with `direction` and the label and `many` of what that direction reads (for a `ONE_TO_MANY` self-relationship,
forward is the parent, so `inverseLabel` and `many: false`, where the one entry used to say `label` and `many: true`);
other entries are unchanged, with no `direction` key, so a client keying by `relationship` alone keeps working if it
keeps the first entry of a name (ADR-031 D42). No default read changes. In code: `RelationshipDirection` (`parse`, `wire`, `fromSource(type)`), a
`Relationship.selfReferencing` flag, `RelatedSide.direction` and `fromSource`, a `direction` argument on
`RelationshipService.side` and on `RelatedRecordService.relatedRecords` and `relatedRows` (defaulting to forward), and
`direction` on `RelatedSideResponse` (left out when null). Link and unlink are unchanged. A generated page keeps one
`RELATED_LIST` per relationship (the forward one), since a component names no direction yet. The agent's
`list_relationships` reports `direction` and `related_records` takes an optional `direction`. No migration. New tests:
`RelationshipSideTest`, the integration suite `SelfRelationshipApiTest` (each relationship type as a self-relationship,
paging and keyset for the inverse read, the `400`s, the listing, own-records-only), and cases in
`RecordReadScopeApiTest`, `PageServiceTest` and `AgentToolCatalogTest`. Docs: [rest.md](api/rest.md) "Relationships"
and "Related records", [metadata-model.md](domain/metadata-model.md), [core.md](modules/core.md).

## 2026-10-08 — Creating and deleting tenants can be kept apart from administering one

`POST /api/organizations` and `DELETE /api/organizations/current` checked `MANAGE_ORGANIZATION`, which `ADMIN` always
passes and the `ADMIN` role of every provisioned tenant holds, so a customer's administrator could create tenants and
drop its own ([#56](https://github.com/wasichai/wasichai/issues/56)). Now both check a new object-less built-in action,
`MANAGE_TENANTS` ([ADR-055](adr/0055-tenant-provisioning-apart-from-tenant-administration.md), ADR-031 D41; amends
ADR-053). The new property `wasichai.organizations.separate-provisioning` (default `false`) decides who holds it: off,
whoever passes the `MANAGE_ORGANIZATION` check, exactly as before; on, only a role granted it with no object, the one
built-in action `ADMIN` does not short-circuit. A service account never holds it (ADR-043). `PUT
/api/organizations/current` stays `MANAGE_ORGANIZATION`, and the `ADMIN` role created by provisioning keeps its six
actions, so it never holds `MANAGE_TENANTS`. In `PUT /api/roles/{name}/permissions` the action is accepted with no
object only (`400` naming `objectName` otherwise), and adding, removing or changing a role's `MANAGE_TENANTS` entry takes
a caller whose own roles hold the grant (`403` otherwise, `ADMIN` included), whatever the switch, so no tenant grants
it to itself; the first holder is one row written by the operator, as the build-your-app guide shows.
`GET /api/auth/me/permissions` lists it third in `capabilities`, through the same check, so by default the
administrator's list gains `MANAGE_TENANTS`; with the switch on, `ADMIN` gets it only with a grant. Declared actions
(ADR-042) may not use the name. The admin audit of provisioning and deletion is unchanged. `CurrentUser` takes the
switch (`CurrentUser(roleQueries, separateProvisioning)`, default `false`) and gains `holdsTenantsGrant`; the property
binds to `WasichaiOrganizationsProperties`. `V15__manage_tenants.sql` extends `permissions_action_valid` and
`object_actions_not_builtin` and adds `permissions_tenants_no_object`; `SchemaParityTest` lists the three as D41
deviations. New tests: `CurrentUserTest`, three cases in `CallerPermissionsServiceTest`, `separate provisioning is off by
default and reaches CurrentUser when on` in `WasichaiAutoConfigurationTest`, one case each in `ObjectActionNameTest`
and `CoreMigrationSqlTest`, the integration suite
`SeparateProvisioningApiTest` (switch on: `ADMIN` and `MANAGE_ORGANIZATION` refused, a `MANAGE_TENANTS` role creates
and deletes, a provisioned tenant's `ADMIN` lacks it, granting through the roles API by a holder only, a service account
refused) and `by default MANAGE_TENANTS is the administrator's, but only a holder of the grant hands it on` in
`OrganizationApiTest`; the administrator's expected `capabilities` gain the third entry in `CallerPermissionsServiceTest`
and `PermissionEnforcementTest`. Docs: [rest.md](api/rest.md) "Organizations" and "Auth",
[authentication.md](security/authentication.md), [core.md](modules/core.md),
[build-your-app.md](guides/build-your-app.md) "Operator and customer tenants".

## 2026-10-08 — A field's default is applied on create

A field took `defaultValue`, stored it and answered it, and nothing used it: a create that left the field out stored
`NULL` or failed on a `required` one, and a `required` field with a default that the caller may not write passed
`RecordService`'s create check and the automation rule check, then failed on `NOT NULL`; every client had to re-apply
each default itself ([#60](https://github.com/wasichai/wasichai/issues/60)). Now every create (`POST`,
`RecordService.create`, `asPlatform`, an automation's `CREATE_RECORD`) fills each attribute key it leaves out with
the field's default; a key sent, `null` included, wins, so `null` still stores `NULL` or is a `400` on a `required`
field (ADR-031 D40). The new `FieldDefaults` parses the stored text through the field type's own handler and hands it
on as the API carries a value (`"5"` becomes `5`), so guards, listeners and the audit row's `after` see it as stored. It
is the field's value, not the caller's input: it is written where the caller's field permissions or `editable: false`
forbid writing the field (only keys the caller sent are refused), which makes the two `defaultValue == null` checks
true. A `RELATION` default is checked like a sent value, in the caller's read scope (D30). A default the type cannot
parse is a `400` naming `defaultValue` when the field is created; `PUT …/fields/{field}` now takes `defaultValue`
(checked the same way, blank clears it), and new `enumOptions` that leave the default out are a `400` naming
`enumOptions`. A blank default is none everywhere. A stored default that no longer parses is a `400` on the field at
record create, fixable with that `PUT`. Updates (`PUT`, `PATCH`) never apply a default, existing records are not
touched (no migration), and the column gets no SQL `DEFAULT`, so a direct insert still gets `NULL`. `AutomationRunner`
takes the `FieldTypeRegistry`. wasichai-ui may stop prefilling defaults (it does not read them today) and needs no
change. New tests: `FieldDefaultsTest`, `RecordServiceDefaultsTest`, the integration suite `FieldDefaultValueApiTest`
(coreOnly) and `a rule's CREATE_RECORD stores the target's defaults` in `AutomationOnlyApiTest`. Docs:
[rest.md](api/rest.md) "Fields" and "Defaults" under Records, [metadata-model.md](domain/metadata-model.md).

## 2026-10-08 — The audit log is append-only in the database

`audit_log` was append-only by convention only: the credential wasichai connects with, by default the one Flyway
migrates with, owns the table and could `UPDATE`, `DELETE` and `TRUNCATE` it, as could app code using
`DatabaseClient` or an operator in `psql` ([#58](https://github.com/wasichai/wasichai/issues/58)). Core's new
`V13__audit_log_immutable.sql` adds `audit_log_guard()` and two triggers, `audit_log_append_only` (`BEFORE UPDATE OR
DELETE`, per row) and `audit_log_no_truncate` (`BEFORE TRUNCATE`), that refuse every such statement for every role
with `42501` and `audit_log is append-only: <operation> is not allowed`
([ADR-054](adr/0054-audit-log-is-append-only-in-the-database.md), ADR-031 D39). Inserts and reads are unaffected. Two
holes: an update that only nulls `document_id` from inside a foreign-key action (wasichai-documents'
`audit_log_document_id_fkey`, `ON DELETE SET NULL`), so deleting a document or a tenant still works; and a purge,
`DELETE` or `TRUNCATE` in a transaction that ran `SET LOCAL wasichai.audit.purge = 'on'`, from a session that logged
in (`session_user`) as the role the new property `wasichai.audit.purge-role` names (`WasichaiAuditProperties`, none by
default, validated as a plain role name). The name reaches the database through the Flyway placeholder
`auditPurgeRole` and the repeatable `R__audit_purge_role.sql`, which runs again when it changes, so only the migration
role can set it; `WasichaiMigrations` takes the audit properties as a fourth constructor argument (the three-argument one stays).
Deleting a tenant still leaves its entries (there is no foreign key to `organizations`). The new bean
`auditLogOwnershipCheck` (`AuditLogOwnershipCheck`, `@ConditionalOnMissingBean`) logs a `WARN` once the app is ready
when the role wasichai runs as can act as the table's owner, and never fails startup. No migration or test support
updated or deleted audit rows, so none changed; the schema-parity catalog lists the two functions and two triggers as
known deviations. New tests: `AuditLogOwnershipCheckTest`, cases in `CoreMigrationSqlTest`, `WasichaiMigrationsTest`
and `WasichaiAutoConfigurationTest`, the integration test `AuditLogAppendOnlyApiTest` (the three statements, the
set-null path, the purge path for the configured login only, a non-owner runtime role, the startup check, the
repeatable migration) and a case in `DocumentsOnlyApiTest` (a tenant with issued documents deleted, its trail kept).
Docs: [build-your-app.md](guides/build-your-app.md) "Two database roles, and a trail nobody rewrites" (the two-role
setup and the purge procedure), [core.md](modules/core.md), [authentication.md](security/authentication.md).

## 2026-10-08 — The caller's permissions report tenant-wide capabilities

`GET /api/auth/me/permissions` answered `admin` and per-object record actions only, so a role granted `MANAGE_METADATA`
or `MANAGE_ORGANIZATION` with no object looked like one granted nothing, and a client either showed admin screens that
answer `403` or hid them from people who may use them ([#53](https://github.com/wasichai/wasichai/issues/53)). Now the
answer carries an additive key, `capabilities`, always present: the object-less built-in actions the caller holds with
no object, in a fixed order (`MANAGE_METADATA`, `MANAGE_ORGANIZATION`), `[]` when none
([ADR-053](adr/0053-the-caller-is-told-their-tenant-wide-capabilities.md), which amends ADR-020; ADR-031 D38). It is
answered by `CurrentUser.hasPermission`, the check the services enforce, so `ADMIN` holds both and a service account
never holds `MANAGE_ORGANIZATION` (ADR-043); a grant on one object counts for neither, and the object's array still
lists record and declared actions only. The list is `CallerPermissionsService.CAPABILITIES`: one more object-less
action is one more entry. `admin` and `objects` are unchanged, byte for byte; no migration, no new route. wasichai-ui
may read `capabilities` and needs no change. New tests: `CallerPermissionsServiceTest`, and the integration cases
`an org-wide MANAGE_METADATA grant is reported as a capability and lets the caller create an object`, `object-level
grants give no capability, and the object's actions are the record ones they always were` and `the administrator holds
both capabilities, admin and objects unchanged` in `PermissionEnforcementTest`, and `a service account's capabilities
never include MANAGE_ORGANIZATION` in `ServiceAccountApiTest`. Docs: [rest.md](api/rest.md) "Auth",
[core.md](modules/core.md), [authentication.md](security/authentication.md).

## 2026-10-08 — The audit list pages by cursor and narrows by period and user

`GET /api/audit` answered the newest 500 rows of the tenant at most, with no period and no user filter, so the rest of
the log was out of reach of the API and "what did user X change between two dates?" had no answer; the record history
had the same cap ([#52](https://github.com/wasichai/wasichai/issues/52)). Now both routes take `from` and `to`
(ISO-8601 instants, `Z` or an offset, `occurred_at >= from AND occurred_at < to`) and `userId`, the list also
`serviceAccount` (by name), and both page with `after=<cursor>`: keyset on `(occurred_at DESC, id DESC)`, one row read
past `limit`, the next cursor in an `X-Next-Cursor` response header only when another row follows, the body still a
JSON array ([ADR-052](adr/0052-audit-pages-by-cursor-period-and-user.md), ADR-031 D37). `limit` keeps its default of
100 and cap of 500 per page. The cursor (`AuditCursor`, built like `RecordCursor`) carries the row's `occurred_at` to
the microsecond, its `id` and a hash of every filter as applied, the route included: a cursor of another filter set is
a `400` naming `after`, as is a malformed one; a malformed `from`, `to` or `userId` is a `400` naming it. The cursor is
taken before ADR-048's read scope drops entries, so a scoped caller may get short or empty pages with a cursor, but
never a skipped or repeated entry. `AuditQueryService` gains `page` and `historyPage` returning `AuditPage(entries,
nextCursor)`; `list` and `history` keep their signatures. `AuditFilter` gains `from`, `to`, `userId` and
`serviceAccount`. Core's default CORS configuration exposes `X-Next-Cursor`. `V12__audit_user_index.sql` adds
`audit_log_user_time_idx (organization_id, user_id, occurred_at DESC)` (core has no `V11`). New tests:
`AuditPagingTest`, cases in `CoreMigrationSqlTest` and `WasichaiAutoConfigurationTest`, the integration test
`AuditPagingApiTest` (1,200 rows at `limit=500`: every row once, in order, the last page without a header; period,
user, service account and their combinations with object, record and operation; the `400`s; the unchanged default;
the history; a scoped caller; `EXPLAIN` showing the new index), and the index as a D37 deviation in
`SchemaParityTest`. Docs: [rest.md](api/rest.md) "Period, user and pages", [core.md](modules/core.md).
Plan: [2026-10-08-audit-paging.md](superpowers/plans/2026-10-08-audit-paging.md).

## 2026-10-08 — Records: ETag, If-Match in the write itself, and a partial PATCH

A record `PUT` was a full replace with the last writer winning: a client that knew some fields blanked the others, and
two people (or a person and an automation) editing one record silently lost an edit; an app's own `updatedAt` check
before the write left a window open ([#51](https://github.com/wasichai/wasichai/issues/51)). Now `GET`, `POST`, `PUT`
and the new `PATCH` of a record, and a workflow transition, answer `ETag: "<updatedAt>"`, the instant exactly as the
JSON writes it, so a list item's `updatedAt` gives its ETag too; CORS exposes `ETag`
([ADR-051](adr/0051-optimistic-locking-and-partial-update-of-records.md), ADR-031 D36). `PUT`, `PATCH`, `DELETE` and
`POST …/transitions/{name}` take `If-Match`: the write carries `AND CAST(EXTRACT(EPOCH FROM updated_at) * 1000000 AS
bigint) = ANY(:expected)` in its own `UPDATE` or `DELETE`, so of N writers holding one version exactly one wins. No row
matched and the caller still reads the record: `412` problem+json naming `If-Match`
(`wasichai.core.common.PreconditionFailedException`), nothing stored, audited or told; gone or out of reach: `404`, as
ADR-048 answers. A weak tag never matches; a malformed header is a `400` on `If-Match`; none, or `*`, is the old write.
Every other refusal comes first and keeps its status, and on the delete that checks append-only references under a row
lock (ADR-044) the compare sits in that same `DELETE`. Link and unlink take no `If-Match`: they change no record row.
The version is `updated_at`, now set by `clock_timestamp()` on update and transition instead of `now()`, so two writes
in one transaction differ; no migration, and `version` stays a reserved name without a column. `PATCH
/api/objects/{object}/records/{id}` merges `attributes` (only the keys sent are written, `null` clears) under every rule
of `PUT`, through one shared path in `RecordService`; a guard sees the stored record with the sent keys over it. Its own
answers: `400` on a key that is no attribute, `403` on an `editable: false` field (where `PUT` ignores both); a field
the caller's roles may not write stays a `400`, as on `PUT`. In-process: new overloads
`RecordService.update(…, reason, expectedUpdatedAt: Instant?)` and `delete(…, reason, expectedUpdatedAt)`, the new
`RecordService.patch(…)`, and `WorkflowService.apply(…, reason, expectedUpdatedAt: List<Instant>?)`; the `RecordStore`
port gains `updateIfUnchanged`, `deleteIfUnchanged` and `transitionStateIfUnchanged`, whose default bodies refuse, so an
app's own store keeps compiling. New tests: `RecordETagTest`, `RecordServicePreconditionTest`, cases in
`PhysicalTableRecordStoreTest`, the integration test `RecordPreconditionApiTest` (ETag round trip, two clients, eight
concurrent writers with one `If-Match`, `PUT` without it, stale delete, weak and malformed tags, `PATCH` rules and its
audit `changes`, `appendOnly`/`apiOnly`/`requiresReason`, the locked delete, two writes in one transaction) and a case in
`WorkflowOnlyApiTest`. wasichai-ui may adopt `If-Match` and `PATCH`; it needs no change to keep working (ADR-032).
Docs: [rest.md](api/rest.md) "Concurrent edits" and "Partial update", [core.md](modules/core.md),
[workflow.md](modules/workflow.md), [build-your-app.md](guides/build-your-app.md) "Two people edit the same record".
Plan: [2026-10-08-record-preconditions.md](superpowers/plans/2026-10-08-record-preconditions.md).

## 2026-10-08 — A correlation id and the source of every change on the audit row

`audit_log` could not tie a row to the request that wrote it, nor say what wrote it: a person through the API, an app's
own job, the platform, an automation or an import all looked alike, and core had no correlation id at all
([#50](https://github.com/wasichai/wasichai/issues/50)). Now a core `WebFilter`, `CorrelationIdWebFilter` (bean
`correlationIdWebFilter`, first of all filters, ahead of Spring Security's), keeps a request's `X-Correlation-Id` when
it is one value matching `^[A-Za-z0-9._-]{1,64}$`, generates a UUID otherwise (a malformed or oversized value is
replaced, never echoed), sets it on every response right before commit, a `401` from the security chain included, and
puts it in the Reactor context with the source `api`
([ADR-050](adr/0050-correlation-id-and-change-source-on-audit-rows.md), ADR-031 D35). `AuditService.record` reads both
from there, so no signature changed. `V10__audit_origin.sql` adds `audit_log.correlation_id` and `audit_log.source`,
nullable, with `NOT VALID` `CHECK`s on their character classes and the index
`audit_log_correlation_idx (organization_id, correlation_id)`. The source is set by code only
(`wasichai.core.platform.ChangeOrigin`, under a private context key): `api` for any write while serving a request (admin
rows of ADR-049 included), `platform` for `RecordService.asPlatform`, the app's label for the new overload
`asPlatform(organizationId, source = "job:retention") { }` (`^[A-Za-z0-9._:-]{1,64}$`, else `IllegalArgumentException`
before the block runs), `automation:<rule>` for a rule's actions, `app` for an in-process write nothing labelled.
Automations run later, from the queue, so the dispatcher stores the id on the run (`automation_runs.correlation_id`,
automation's `V2__run_correlation_id.sql`) and the runner runs the actions inside
`ChangeOrigin.within("automation:<rule>", id)`: their rows, an issued document's and the runs they queue keep the
request's id; the audit `user_id` stays null as before. `AuditEntry` gains `correlationId` and `source`, left out when
null (every older row), and `GET /api/audit` takes `correlationId=` and `source=` (exact, blank is none), under the same
read rules. The id also reaches the MDC as `correlationId`: core registers a context-propagation accessor (new
dependency `io.micrometer:context-propagation`, Boot-managed) and defaults `spring.reactor.context-propagation=auto`; an
app may set `limited`. New tests: `CorrelationIdWebFilterTest`, `ChangeOriginTest`, `AutomationDispatcherTest`, cases in
`RecordServicePlatformTest`, `CoreMigrationSqlTest`, `AutomationMigrationSqlTest`,
`WasichaiEnvironmentPostProcessorTest` and `WasichaiAutoConfigurationTest`, the integration test `AuditOriginApiTest`
(header kept, generated, replaced, on a `401`; api, platform, labelled and app rows; filters; old rows; field
permissions and admin rows under the filter) and two cases in `AutomationOnlyApiTest`; `SchemaParityTest` lists the new
columns as D35 deviations. Docs: [rest.md](api/rest.md) "Correlation id" and "Audit and history",
[core.md](modules/core.md), [automation.md](modules/automation.md), [build-your-app.md](guides/build-your-app.md)
"Background work", [authentication.md](security/authentication.md).
Plan: [2026-10-08-audit-origin.md](superpowers/plans/2026-10-08-audit-origin.md).

## 2026-10-07 — Admin changes in the audit log: who granted, who dropped, who switched it off

`audit_log` only knew record writes, so nobody could answer "who granted this role `DELETE`?", "who turned off
`requiresReason`?" or "who dropped this field and its data?" ([#49](https://github.com/wasichai/wasichai/issues/49)).
Now every change to users (create, update, roles, units, delete), roles, permission and field-permission sets, service
accounts (create, update, secret rotation, delete), organizational units, objects (flags, indexes, uniques, declared
actions), fields, relationships and the tenant (provision, rename, delete) writes one row of the same table, in the
change's own transaction ([ADR-049](adr/0049-admin-changes-in-the-audit-log.md), ADR-031 D34). Rows carry a reserved
`object_name` no object can have (`admin:user`, `admin:role`, `admin:permission`, `admin:service-account`,
`admin:org-unit`, `admin:object`, `admin:field`, `admin:relationship`, `admin:organization`), the entity's id, the
actor, and the entity before and after, without timestamps and never with a password, hash or client secret (a password
change is `passwordChanged: true`, a rotation `secretRotated: true`). Permission sets are stored whole, one key per
grant, so `AuditDiff` names only the grants that changed. `GET /api/audit?objectName=admin:…` answers them to
`MANAGE_ORGANIZATION` and `[]` to anyone else; an unfiltered list leaves them out, in SQL, for everyone else; field
permissions and read scopes do not touch them; their `CREATE` and `DELETE` list every key. Record entries and the
`audit_log_operation_valid` CHECK are unchanged, and there is no migration: `audit_log` has no foreign keys, so a deleted
tenant's rows stay. The services write through a new port in `identity`, `AdminAudit` (with `AdminEntity` and
`AdminOperation`), because `metadata`, `admin` and `organization` sit below `audit` in core's DAG; `audit` implements
it as `AuditLogAdminAudit`, bean `adminAudit`. `CurrentUser.hasPermission` answers what `requirePermission` enforces.
Constructors: `MetadataService` (`ObjectActionRepository`, `AdminAudit`), `ObjectActionService`
(`CustomFieldRepository`, `AdminAudit`), and `RelationshipService`, `AdminService`, `ServiceAccountService`,
`OrgUnitService`, `OrganizationService` (`AdminAudit`); `MetadataService.addRelationField` adds a relationship's column
without a field row of its own. New tests: `AdminSnapshotsTest`, `AuditQueryServiceAdminTest`, `AuditLogAdminAuditTest`,
a case in `WasichaiAutoConfigurationTest`, and the integration test `AdminAuditApiTest` (every writer, the read rules,
no secrets, refused and rolled-back calls, the unchanged CHECK). Docs: [rest.md](api/rest.md) "Administration entries",
[core.md](modules/core.md). Plan: [2026-10-07-admin-audit.md](superpowers/plans/2026-10-07-admin-audit.md).

## 2026-10-07 — A read scope: an app keeps a caller to the records of their projects

`own_records_only` was the only read rule below the object, and it narrows by who created a row. SGSPE runs several
projects in one tenant and must authorize by project, territory and region, so a person on project A must not read
project B's records anywhere: lists, counts, maps, histories or the assistant
([#48](https://github.com/wasichai/wasichai/issues/48)). Core gains a **`RecordReadScope` SPI**
([ADR-048](adr/0048-a-read-scope-narrows-what-a-caller-reads.md)): `suspend fun criterion(caller, definition)` returns
a `RecordCriterion`, `null` for no restriction, or one that matches nothing (`false`) for an empty scope. Every bean
is collected in `@Order` by one non-replaceable `RecordReadScopes` and ANDed, each in its own parentheses behind the
tenant and owner filters, into every read of the object, next to `AccessPolicy.ownerFilter`: `RecordService` list,
count, get and `rows`, the lookups before update and delete, related records on both sides and the record the walk
starts from, link and unlink, the `RELATION` target check of D30, `AuditQueryService.history` and `list`, and the
workflow module's transitions. GIS features and the agent's tools read through those services, so they follow. Out of
scope answers as missing: `404`, or the `400` of a `RELATION` value naming no record; `/api/audit` leaves those
entries out, and those of a deleted record for every caller with a scope on its object. Asked for people and service
accounts, never for `ADMIN`, the platform or automations; it is handed the object's full definition, so it may filter
on a field the caller cannot read. With no bean nothing changes (same SQL, same answers), so there is no ADR-031 entry
and no migration or route. Port and constructor changes: `RecordStore.findById` takes `criteria` (an app's own store
passes it on), `RelatedRecordService.relatedRows` an optional `reader`, and `RecordService`, `RelatedRecordService`,
`RelationTargets`, `AuditQueryService` and `WorkflowService` a `RecordReadScopes`. Audit asks through a port of its own,
`AuditRecordScope`, because it sits below `data` in core's DAG. Not reached: GeoServer layers, wasichai-documents (it
skips `own_records_only` too) and notification links. New tests: `RecordReadScopesTest`, `RecordServiceReadScopeTest`,
`RelationTargetsReadScopeTest`, `AuditQueryServiceScopeTest`, cases in `PhysicalTableRecordStoreTest` and
`WasichaiAutoConfigurationTest`, and the integration tests `RecordReadScopeApiTest` (two callers with different scopes
on the same objects, across every core route) and `RecordReadScopeModulesTest` (GIS features, the agent's tools and
workflow transitions). Docs: [build-your-app.md](guides/build-your-app.md) "Who reads which records",
[core.md](modules/core.md), [rest.md](api/rest.md) "Read scope", [authentication.md](security/authentication.md).
Plan: [2026-10-07-record-read-scope.md](superpowers/plans/2026-10-07-record-read-scope.md).

## 2026-10-06 — Notifications for people, roles and organizational units

Municipal staff learned what they had to do only by opening the right screen, and the urgent cases were log lines
nobody read. Now wasichai tells them, by person, role or unit, within a window, and the UI will call it "Alertas".
Core gains **organizational units** ([ADR-045](adr/0045-organizational-units.md), ADR-031 D31): a tree per
organization (migration `V9`, tables `org_units` and `user_org_units`), membership many to many, codes that never
change, routes `/api/org-units`, `PUT /api/users/{id}/org-units` and `GET /api/auth/me/org-units`, and `orgUnits` on
every user answer. Units grant nothing and are not in the token. Modules reach them through two ports,
`OrgUnitDirectory` and `UserDirectory`, and background work gets `OrganizationRepository.ids()` and
`Connections.unpooled`. The pages module lets a `TAB` carry a **key** (ADR-031 D33), unique in its page, and generated
pages key theirs `DETAILS`, `RELATED`, `HISTORY` and `MAP`, so a link can name a tab. The new opt-in module
**`wasichai-notifications`** ([ADR-046](adr/0046-notifications-module.md), ADR-031 D32) stores `INFO`, `WARNING` and
`ACTION` notifications whose audience (everyone, a user, an email, a role, a unit and its subtree) is matched when the
inbox is read, with a link to a record and tab, a route or a URL. Four producers write the same table: administrators
over `/api/notifications`, app code through the `Notifications` bean (inside the caller's transaction, lenient about
people, strict about format), `NotificationSource` beans run by the module's own loop once per cluster and per
interval, and date rules over `DATE`/`DATETIME` fields at `/api/objects/{object}/notification-rules`. What a source or
a rule produces is keyed: the same content writes nothing, and what it stops reporting is resolved. People read,
dismiss, snooze and read-all at `/api/auth/me/notifications`, and get their summary **live over Server-Sent Events**
([ADR-047](adr/0047-server-push-over-sse-and-listen-notify.md)): writers `pg_notify` inside their transaction, one
`LISTEN` connection per replica wakes the streams, and a 60-second refresh floor keeps them right when it cannot. The
stream takes its token from the `Authorization` header only and ends at the token's expiry. Without the module every
notifications route is `404`. New tests: `OrgUnitApiTest`, `OrgUnitDirectoryTest`, the `notificationsIt` suite
(`InboxApiTest`, `NotificationsAdminApiTest`, `NotificationsPublishTest`, `NotificationSourceTest`,
`NotificationStreamApiTest`). Docs: [modules/notifications.md](modules/notifications.md). Design and plans:
[the spec](superpowers/specs/2026-10-06-notifications-design.md),
[backend](superpowers/plans/2026-10-06-notifications-backend.md),
[wasichai-ui](superpowers/plans/2026-10-06-notifications-wasichai-ui.md),
[srtm](superpowers/plans/2026-10-06-notifications-srtm-adoption.md) and
[caja](superpowers/plans/2026-10-06-notifications-caja-adoption.md).

## 2026-10-06 — Refactors: one gate and one description per record write, one nullable bind, one role assignment

An architecture review of the libraries found three pieces of code kept in several copies that had to change together.
They are now in one place each, with no change in behaviour: same REST answers, same SQL effects, same audit rows,
same listener calls. Plan: `docs/superpowers/plans/2026-10-06-core-refactors.md`.

- **`RecordService`.** `create`, `update` and `delete` each repeated the gate in front of a write (reason, caller,
  object, api-only, permission, disabled) and built the guard's `RecordWrite`, the audit row and the `RecordChange`
  from the same five facts, three times over. Every rule added to the write path (ADR-040, ADR-041, D29, D30) touched
  all three. Now a private `open(...)` runs the gate in the same order and returns a `Write`, and `Write.guard(...)`
  and `Write.recorded(...)` tell guards, the audit log and listeners about it, so the three cannot drift apart. The
  audit row names the object by its stored name, which is the path's name and the one history reads by. New test:
  `RecordWriteTrailTest`, which pins what each write tells the three and the order of the checks, and passed on the
  old code first.
- **`bindNullable`.** R2DBC refuses `bind(name, null)`. Core kept an internal helper in `metadata`, which `data`
  imported; wasichai-pages and wasichai-automation kept private copies (pages' said so in a comment); and about a dozen
  call sites in core and documents wrote the `if (x == null) bindNull(...) else bind(...)` by hand. One public pair now
  lives in `wasichai.core.platform` (`bindNullable(name, value)`, boxed type, and `bindNullable(name, value, type)`),
  and those copies and call sites use it. New public API, nothing removed that was public. New test: `BindsTest`.
- **Role assignment.** `AdminService` (users) and `ServiceAccountService` each resolved role names in the tenant and
  replaced a user row's roles, with the same SQL and the same errors. An internal `RoleAssignments` does it for both;
  a service account still refuses `ADMIN` before the lookup, name by name. Its role inserts now skip a role already
  held, as the users' always did: the only difference, and only two saves of the same account racing could see it.
- **Permission payloads.** `PUT /api/roles/{name}/permissions` read an object's whole definition once per entry that
  named it, twice for a declared action, and `PUT /api/roles/{name}/field-permissions` once per field entry. Each
  object is now read once per request. The action is still judged before the object, so the same payload gets the
  same error.

No constructor, bean or REST contract changed.

## 2026-10-06 — Theme components with a second user go up to wasichai-ui

Two components srtm-ui wrote for its `portal-tributario` theme move into wasichai-ui, because caja-ui, which copied
them, is their second user (wasichai-ui rule 6): `Alert` in `@wasichai/ui`, a message in four tones (`success`,
`warning`, `danger`, `notice`) with a bold title and a dismiss check, and `NavTree` in `@wasichai/core`, the foldable
tree menu, with its nodes and the rule for the current leaf (its own route, then `alsoAt`, then the longest start of
the path). `NavTree` lives in core because it needs `react-router`. Their names are English and their words are in
core's bundle (`common.dismissAlert`, `common.goHome`, `common.hideMenu`); their hooks are `data-slot`s (`alert` with
`data-tone`, `nav-tree*`), and the `portal-tributario` sheet paints them with two new partials, `alerts.css` and
`nav.css`. Light and dark do not change. They ship in wasichai-ui 0.5.0, promoted from `dev` to `main` and released
without a dev pre-release; srtm-ui and caja-ui adopt it and delete their copies, and caja-ui's alerts gain the
prototype's box under the theme, which it never had copied.
`BandaTitulo`, `PasosGalon`, `BarraInstruccion` and `useVarianteTema` stay in the apps
([wasichai/wasichai-ui#14](https://github.com/wasichai/wasichai-ui/issues/14) stays open for them). Design and plans:
[the spec](superpowers/specs/2026-10-06-theme-components-design.md),
[wasichai-ui](superpowers/plans/2026-10-06-theme-components-wasichai-ui.md),
[srtm-ui](superpowers/plans/2026-10-06-theme-components-srtm-ui.md) and
[caja-ui](superpowers/plans/2026-10-06-theme-components-caja-ui.md).

## 2026-10-03 — A RELATION value names only a record the caller can read

Since "A RELATION value naming no record is a 400" (below), a `RELATION` value had to name a record of the writer's organization, and
nothing more: an own-records-only caller could point a relation at another user's record, and a caller without `READ` on the target
object at any of its records, and the accepted write told them the id existed (issue #39). Now, when a person or a
service account who is not `ADMIN` writes, the target must also be one they can read: `READ` on the target object,
and created by them when every role they hold is own-records-only. Both rules are folded into the same one read per
target object, with bound values: `… AND EXISTS (<permission rule>) AND (created_by = :userId OR NOT <owner rule>)`.
The rule SQL now lives in one place, `RoleQueries.permissionQuery` and `AccessPolicy.ownRecordsOnlyQuery` (internal),
and `RoleQueries.hasPermission` and `AccessPolicy.ownRecordsOnly` use it too. A target out of scope gets exactly the
answer for a missing one (`400`, "Invalid value for '<field>'", `errors[].field`), and nothing is stored. `ADMIN`, the
platform and automations keep the organization-only check. A value an update leaves as stored is still not looked up,
so an update keeping a link the caller cannot see goes through. `RecordWriteGuards.beforeWrite` takes an optional
third parameter, `reader: AuthenticatedUser?` (default `null`, organization only), which `RecordService` passes on
create and update; it must be the user of the `RecordWrite`, and a write with a user that sets a `RELATION` value
without it throws `IllegalStateException` (fail closed; links, transitions and deletes set none).
`RelationTargets.rejectMissing` takes the same optional `reader`. Public Kotlin API: source compatible, not binary
compatible. New tests in `RelationTargetApiTest`, `RelationTargetsTest` and `RecordServiceTest`. ADR-031 D30.
## 2026-10-03 — Integration tests bind their server to 127.0.0.1

`GeometryWireParityTest` once failed with `404` on all five cases under load (issue #34). The failing step was the
login every test starts with, and wasichai's login never answers `404`: another process had answered. Reproduced on
macOS: the test server listened on every address of its random port, the kernel lets another process bind
`127.0.0.1` on that same port, and the more specific socket gets every `localhost` request. Any local HTTP server
doing that (an IDE, a tool) turned the suite's login into its `404`. Linux refuses that bind, so CI never saw it.
`WasichaiIntegrationTest` now sets `server.address=127.0.0.1`: a second `127.0.0.1` bind on the port is refused.
`bearer()` fails with the URL, status, response headers and body instead of the status alone. New test:
`TestServerPortTest` (coreOnly), which binds a `404` server on the test server's port and logs in through it.

## 2026-10-03 — A RELATION value naming no record is a 400

A `RELATION` value was only checked to be a UUID; the column's foreign key refused one naming no record, and since
0.3.0 that answered `409` "…does not exist any more", meant for the append-only delete race (ADR-044), not for a client
that sent a wrong id (issue #33). Now `RecordWriteGuards.beforeWrite`, which every write path calls before the store
write (the record API, the platform, automation `UPDATE_FIELD` and `CREATE_RECORD`), looks the values up: one
tenant-filtered `SELECT id … WHERE id = ANY(:ids)` per target object, only for `RELATION` values sent, not `null` and,
on an update, different from the stored one. It runs after the built-in `appendOnly` and `requiresReason` rules and
before the app's guards. A value naming no record of the writer's organization, or a record of another one, is
refused with "Invalid value for '<field>'" on the field (`400` over REST, a failed run for an automation), the same
either way, and nothing is stored. A record deleted between the check and the write still fails the foreign key with
`409`. The link route keeps its `404` for an `otherId` that names no record. New class `RelationTargets` (bean
`relationTargets`, no `@ConditionalOnMissingBean`); `RecordWriteGuards`' constructor takes it as a new second
parameter (public API). New tests: `RelationTargetApiTest`, `RelationTargetsTest`, and a case in
`AutomationWriteRulesTest`. ADR-031 D29.

## 2026-10-03 — wasichai-ui 0.4.1 keeps the permissions its roles page does not show

wasichai-ui 0.4.1 ([wasichai/wasichai-ui#25](https://github.com/wasichai/wasichai-ui/pull/25)) fixes the roles page:
on save it keeps every permission it does not render (declared actions, denies), and it shows each object's declared
actions in an "Acciones propias" column. This resolves the hazard ADR-031 D26 and ADR-042 describe, where saving a
role there deleted its declared grants.

## 2026-10-03 — The append-only delete check holds a lock on the record

`RecordService.delete` refused a record an append-only record points at (ADR-040), but checked and deleted in separate
statements: an append-only insert pointing at the record could commit in between, and the delete's `ON DELETE SET
NULL` or join-table `CASCADE` then changed the new append-only row unaudited. Now, when an append-only object can point
at the record, a `SELECT … FOR UPDATE` on the record, the checks, the guards and the delete run in one transaction
(joining the caller's, opening one otherwise). A concurrent insert either commits first and is seen (`409`), or waits
and then fails its foreign key. Objects no append-only object can point at keep the old path, with no transaction and
no lock. Inside a caller's transaction the locked part runs inline in it, so a refusal stays the caller's to catch.
The guards run before the lock. An insert that arrives after the lock fails its foreign key, and a foreign-key violation
now answers `409` instead of `500` (ADR-031 D28). `AppendOnlyReferences.rejectDelete` became `deleting(…, guard) { }`,
and its constructor takes a new `transactions: () -> TransactionalOperator` parameter (public API). New tests: both
orders of the race, interleaved through a held transaction and `pg_blocking_pids`; a refused delete caught inside a
caller's transaction; a `MANY_TO_MANY` link where the deleted record is the target; a `RELATION` made by a
`ONE_TO_MANY` relationship. `AutomationDrainTest` now waits for a count of drains instead of asserting a
count after a fixed 600 ms. Decision: [ADR-044](adr/0044-append-only-delete-check-under-a-row-lock.md).

## 2026-10-02 — Service accounts for server-to-server callers

The only way in was an email and a password, so systems that post to the API server to server (caja's payment-order
origins) each used a person-shaped user whose password lived in their configuration, and the system's identity was a
field of the request rather than of the principal: any of them could post under another's key (issue #17). Now an
organization has service accounts. An administrator manages them at `/api/service-accounts` (`MANAGE_ORGANIZATION`,
own tenant only): create with a name and roles, list, enable or disable, replace roles, rotate the secret, delete. The
server generates the secret (256 bits), shows it on create and rotate only, and stores its `PasswordEncoder` hash. The
caller trades client id and secret at the public `POST /api/auth/token` for a JWT with its roles, its organization and
`service_account: "<name>"`, valid for `wasichai.security.jwt.service-account-ttl` (15 minutes by default); every
refusal is the same `401 Invalid client credentials`. `AuthenticatedUser.serviceAccount` carries the name (`null` for a
person), so an app binds the caller's identity to the principal. A service account never administers the tenant: no
`ADMIN`, and every `MANAGE_ORGANIZATION` check refuses it. Each account is backed by a disabled `users`
row with the same id and an unusable password, hidden from `/api/users`, so foreign keys to `users` (automation runs, issued documents,
preferences) take its id, and audit entries it makes answer `serviceAccount`. Revoking stops new tokens; one already
issued lives out its short TTL. Core migration `V8__service_accounts`; the new table and routes are ADR-031 D27.
Decision: [ADR-043](adr/0043-service-accounts.md).

## 2026-10-02 — An object declares its own actions

Permissions were a closed set of six actions, so an app with privileges that are not CRUD either split each one into an
object of its own, to grant it as a `CREATE` there, or checked it by role name in its own code, where
`GET /api/auth/me/permissions` could not report it (issue #16). Now an object declares actions as metadata, through
`GET/POST /api/metadata/objects/{object}/actions` and `DELETE …/actions/{action}`: an upper-snake name that cannot be a
built-in action, and a label. `PUT /api/roles/{name}/permissions` grants one on the object that declares it; anywhere
else it is still `400 Unknown action`. `CurrentUser.requirePermission(user, "ANULAR_AJENO", objectId)` checks it with
no change, `ADMIN` holds them all, and `GET /api/auth/me/permissions` lists the ones the caller holds after the record
actions. Core migration `V7__object_actions` adds the `object_actions` table and lets `permissions` point at it through
a generated column and a cascading foreign key, so a grant of an undeclared action cannot be stored and removing a
declaration removes its grants. Decision: [ADR-042](adr/0042-app-declared-actions.md).

## 2026-10-02 — A change reason on record writes, required per object

caja's rule 10 is that every data change carries an observation, and nothing is saved without one; the audit log had
no place for it ([#19](https://github.com/wasichai/wasichai/issues/19)).
[ADR-041](adr/0041-a-change-reason-on-record-writes.md) adds an optional `X-Change-Reason` header to every record
write route (record `POST`/`PUT`/`DELETE`, link and unlink, workflow transitions) and an optional `reason` to
`RecordService.create`/`update`/`delete`, `RelatedRecordService.link`/`unlink` and `WorkflowService.apply`, as
overloads beside the old signatures. It is trimmed, blank counts as none, capped at 500 characters, refused with
control characters other than tab and line breaks, taken as is or in the RFC 8187 `UTF-8''` form (what non-ASCII text
must use), and stored on the write's audit row (both rows for a link); `GET /api/audit` and the record history return
it as `reason`. An object flag `requiresReason` (create, `PUT` with left out = unchanged, every object response)
refuses a write without a reason with `400` on `reason`, nothing stored; the check sits in `RecordWriteGuards`, so it
holds on every path, the platform included, and `RecordWrite.reason` lets an app's guard judge the text. Automation
writes carry `automation '<name>'`. `AuditService.record` gained a `reason` parameter (an override must add it), and
`RecordWrite` a trailing `reason` property: source-compatible, but a binary break of its constructor and `copy` for a
compiled app or module (recompile). Migration `V6__change_reason` adds `audit_log.reason` and
`custom_objects.requires_reason`, a schema- and wire-parity deviation (ADR-031 D25). `ChangeReasonTest`,
`RecordWriteRulesTest`, `ChangeReasonApiTest` (wasichai-core), `WorkflowWriteRulesTest` and `AutomationWriteRulesTest`
pin it.

## 2026-10-02 — Append-only objects, a pre-write guard, and api-only objects

Receipts, annulments and a payment outbox are append-only by rule, for everyone, and the generic record API was a
second door around an app's own endpoints ([#15](https://github.com/wasichai/wasichai/issues/15)).
[ADR-040](adr/0040-append-only-objects-and-a-pre-write-guard.md) adds two object flags and an SPI.
`appendOnly: true` refuses `UPDATE` and `DELETE` of its records with `409` for everyone, `ADMIN`, the platform and
automations included, and counts a workflow transition and a link or unlink touching one of its records as an update;
deleting the object, one of its fields or a relationship holding its values is refused too until the flag is switched
off. `apiOnly: true` makes the generic record API (`/records` writes, link and unlink) answer `403`, while in-process
`RecordService` calls still write. `RecordWriteGuard` beans run in `@Order` before every record write on every route
(record API, related records, `RecordService` as a user or the platform, workflow transitions, automation actions); a
throw aborts it with nothing stored, audited or notified. Both flags are in the create request, `PUT` (left out =
unchanged) and every object response; migration `V5__object_write_rules` adds the two columns, a schema- and wire-parity
deviation (ADR-031 D24). `RecordService`, `RelatedRecordService`, `WorkflowService` and `AutomationRunner` take a
`RecordWriteGuards` constructor argument, and the REST controllers now call `internal` `viaApi` overloads, so an app
subclass that overrides the public `create`/`update`/`delete` of `RecordService` or `link`/`unlink` of
`RelatedRecordService` is no longer reached by the REST routes (use a `RecordWriteGuard`). On an append-only end a
no-op link or unlink answers `409` instead of `204`, deleting an object that shares a join table with an
append-only one is refused, and so is deleting a record an append-only record points at through a `RELATION` field
or a join row (the database's `SET NULL` / `CASCADE` would change it unaudited). Objects without the flags behave
exactly as before. A guard runs in the caller's coroutine, so an app can mark its own in-process writes with a
coroutine-context element and refuse unmarked ones. `RecordWriteRulesTest`,
`WriteRulesApiTest`, `WriteGuardCoroutineApiTest` (wasichai-core), `WorkflowWriteRulesTest` and `AutomationWriteRulesTest` pin it.

## 2026-10-02 — Background work runs RecordService as the platform, and takes a cluster lock

caja-backend publishes its outbox in-process and needs record writes with no user behind them plus one publisher per
database, not one per replica ([#18](https://github.com/wasichai/wasichai/issues/18)). Apps used to write the physical
tables through `DatabaseClient` and call `AuditService` with a null user, which is internal API.
[ADR-039](adr/0039-background-work-runs-as-the-platform-with-a-cluster-lock.md) adds two supported pieces to core.
`RecordService.asPlatform(organizationId) { }` runs every `RecordService` call in the block in that organization with
no permission check (like `ADMIN`) and no user: `created_by`, `updated_by`, the audit `user_id` and
`RecordChange.userId` are null, as an automation's audit rows already were (ADR-016). It lives in the Reactor context
under a key only core can name, so it composes with `TransactionalOperator` either way round (ADR-038), and it throws
inside a request, with a token or anonymous, so a request never becomes the platform. `ClusterLock` (a
`@ConditionalOnMissingBean` bean) wraps PostgreSQL advisory locks: `tryLock(key)` returns a lease or null without
waiting, held on an unpooled connection and released by an explicit unlock before the close, and
`withXactLock(key) { }` waits and holds the lock until the transaction ends, joining the caller's. Keys are strings
hashed by SHA-256, pinned by a test. **Breaking for `RecordStore` implementers:** `RecordStore.insert`/`update` now
take `userId: UUID?`. An app's own `RecordStore` no longer compiles until it changes those two types, and one that is
not rebuilt gets a `NullPointerException` at runtime on the first platform write. `AutomationRunner` now runs a rule
triggered by a platform write instead of failing it for lack of an acting user.
`PlatformRecordServiceTest` and `ClusterLockTest` (wasichai-core) and a new case in `AutomationOnlyApiTest` pin it.
Requests behave exactly as before; the build-your-app guide has a "Background work" section.

## 2026-10-02 — RecordService joins the caller's transaction, and it is supported

[caja-backend](https://github.com/wasichai/caja-backend) charges payment orders: a turno, a receipt, its lines, the
orders and an outbox event must commit together. `RecordService` already did join a transaction the caller opened,
because every write, the audit row and the listeners' writes go through R2DBC `DatabaseClient` and so onto the
connection the transaction holds, but nothing in wasichai said so or tested it, and ADR-024 calls an implementation
detail unsupported. [ADR-038](adr/0038-record-service-joins-the-callers-transaction.md) makes it supported API: an app
wraps its calls in `TransactionalOperator.executeAndAwait { }`, and a failure at the end, in a listener or in the app's
own code, leaves no record and no audit row. `RecordServiceTransactionTest` in wasichai-core pins it (a failing
listener, an explicit throw, the committing case, the same writes with no transaction, the security context inside the
block). There is no `RecordService.inTransaction { }` helper: it would only wrap Spring's operator, and an abstraction
needs a second user. No behaviour changed; the guide ("Write several records atomically") and the architecture overview
link the ADR.

## 2026-10-02 — Composite unique constraints, and a repeat as a 409

An object can declare `uniqueConstraints: [["sistema_origen", "referencia_externa"]]`, in the shape of `indexes` and
validated by the same `FieldSets` path. The list is stored in metadata (core migration `V4__unique_constraints.sql`)
and each entry is a real `UNIQUE (a, b, …)` on every organization's table, built through
`ObjectSchemaManager` under a derived name (`<table>_uq_<hash>`) when the model is applied, and dropped when the
declaration goes. Adding one that existing records already repeat is a `409` naming `uniqueConstraints`, and the
metadata stays as it was; making a field `unique` over repeated values is a `409` naming `unique`. A field or
relationship that a unique constraint names cannot be deleted (`409`), and toggling a field's `unique` now drops only
its own one-column constraint, never a set that names it. As with `unique`, `NULL`s are distinct. A record write that repeats a unique value,
single-field or composite, now answers `409` problem+json with `errors[]` naming the constraint's fields, where it was
a `500`: the driver names the constraint and the catalog gives its columns, and no value is echoed back. ADR-037
records the decisions and ADR-031 D23 the differences from the original. For Kotlin callers, `ConflictException`
takes an optional list of violations and `GlobalExceptionHandler` an optional resolver of a violation's fields; core
compiles against the r2dbc PostgreSQL driver, which the starter already brings at runtime. Tested by `FieldSetsTest`,
`ObjectSchemaManagerTest`, `CompositeUniqueApiTest` (second organization, update, existing repeats, delete guards),
`FieldApiTest` (core and parity) and `SchemaParityTest`. Closes #14.

## 2026-10-02 — Declared indexes, lists without a count, keyset reads

A field can be `indexed: true` and an object can list composite `indexes: [["anio", "predio"]]`. Every `RELATION`
column is indexed whether declared or not, because PostgreSQL does not index a foreign key. The indexes are stored in
metadata (core migration `V3__declared_indexes.sql`) and built through `ObjectSchemaManager` on every organization's
table as its model is applied, under names derived from the column list (`<table>_ix_<hash>`). They are dropped when
the declaration goes. Applying the same metadata twice changes nothing. `DeclaredIndexReconciler` runs at startup and
builds what the metadata declares and the catalog lacks, which is how tables from before this change get their
relation indexes (`wasichai.metadata.reconcile-indexes=false` switches it off).

A record list takes `?count=false` (`RecordQuery.count`) to skip the `COUNT(*)`, and its `totalElements` and
`totalPages` are then `null`. Every page now carries `nextCursor` when another row follows, and `?after=<cursor>`
(`RecordQuery.after`) resumes strictly after that row's `(sort value, id)`, the pair #20 made unique. Reading a large
set therefore costs one pass, and every row comes back once, tied ones included. `after` with `page > 0`, or a cursor
from another sort, or a cursor whose value does not cast back to the key's type, is a `400`. An object or a field that
declares no index reads as before, but a default page now carries `nextCursor` whenever another row follows. `count`
and `after` are reserved: they no longer filter a field of that name, and are refused as new field names. A
relationship whose column a composite index names cannot be deleted (`409`). ADR-036 records the decisions and ADR-031
D22 the differences from the original. For Kotlin callers, `CustomObjectRepository` takes a `JsonMapper` as a third
constructor parameter, and `PageResponse.totalElements` and `totalPages` are now nullable (`Long?`, `Int?`). Tested by
`FieldSetsTest`, `ObjectSchemaManagerTest`, `PhysicalTableRecordStoreTest`, `RecordQueryParserTest`,
`PageResponseTest`, `RecordServiceTest`, `DeclaredIndexApiTest` (second organization, `EXPLAIN`, reconciliation) and
`RecordKeysetApiTest`. Closes #21.

## 2026-10-02 — Record lists page in a stable order

A record list ordered by one key only, so rows tied on it (a receipt and its lines share `created_at`) could repeat or
vanish between pages: PostgreSQL does not promise a consistent subset for `LIMIT/OFFSET` over a non-unique `ORDER BY`.
`PhysicalTableRecordStore` now ends every `ORDER BY` with `id`, in the direction of the primary sort (sorting by `id`
adds nothing), and the audit list ends with `a.id DESC`. `RelatedRecordService` pages through the same store, so it is
covered; the admin, metadata and automation lists are not paged. ADR-031 D21 records the difference. Tested by
`PhysicalTableRecordStoreTest` and, with more tied rows than a page, `RecordApiTest`. Closes #20.

## 2026-09-29 — Shared primitives go up to wasichai-ui, and a dev line to release them

Five components srtm-ui wrote for its portal move into wasichai-ui, so caja-ui does not write them again: `ConfirmDialog`,
`Pagination` (renders `data-slot="pagination" data-mode="pages"`, shows "Página x de y" / the
record count), `PageSizePagination` (renders `data-slot="pagination" data-mode="range"`, a range
footer "a–b de n" with a rows picker, for any paging where the caller knows the total) and `PdfDialog` in
`@wasichai/ui`,
and `QueryState` with `LoadingState`, `EmptyState` and `ErrorState` in `@wasichai/core`. The reason is wasichai-ui's rule 6:
an abstraction needs a concrete second user, and caja-ui, being rewritten on wasichai-ui the way srtm-ui is, is the
second user of all five. Markup and behaviour are srtm-ui's; what changes is that they are domain-free. The words moved
to core's `common` bundle (`es` and `en`; `@wasichai/ui` still imports nothing from core), Spanish plurals carry a
`_many` twin because i18next resolves `many` for multiples of 1,000,000, and counts go through i18next's `number` format
(`{{count, number}}`) so an app can swap the formatter. Each carries a `data-slot` hook for themes (`pagination` with `data-mode` `pages` or `range`,
`native-select`, `confirm-dialog`, `pdf-dialog`, `query-state` with `data-state`).
`DataTable` does not change.

The primitives ride a new `dev` line in wasichai-ui: a branch that is a clone of `main` and never merges back, so
nothing of this work reaches `main` before the design is settled. It publishes pre-releases `X.Y.0-dev.N`, the next
minor of the release-please manifest plus a counter (`0.4.0-dev.N` while wasichai-ui is at 0.3.x), under the npm
dist-tag `dev`, so `latest` stays where release-please left it. The upload script reads each package's `latest` before and
after publishing: if it moved, the run fails, and `latest` is put back when the package had an earlier one; on a package's
first publish there is none to restore, so the run fails saying so and `latest` stays until the next release.
A pre-release is published by pushing a tag `vX.Y.0-dev.N` on a `dev` commit (`git fetch --tags && node tooling/dev-release.mjs next`
prints the version; the tag is a `v` before it), not by `workflow_dispatch`: that trigger needs the workflow file on the
default branch, which this line never touches. The workflow refuses a commit that is not on `origin/dev`, uploads every
public package, skipping versions already up so a re-run of the failed jobs finishes a partial upload, and then creates the
GitHub prerelease. The first, `0.4.0-dev.0`, is cut once both wasichai-ui branches are merged into `dev`; srtm-ui adopts it.
Design and plans:
[the spec](superpowers/specs/2026-09-29-metadata-ui-design.md),
[wasichai-ui phase 1](superpowers/plans/2026-09-29-metadata-ui-f1-wasichai-ui.md) and
[srtm-ui phase 1](superpowers/plans/2026-09-29-metadata-ui-f1-srtm-ui.md).

## 2026-09-28 — Success text passes AA in light

Light `success` goes from `oklch(58% 0.13 155)` to `oklch(52% 0.13 155)` with wasichai-ui's next release, so success
text, badges and icons reach WCAG AA: 5.0:1 on `surface` and 4.6:1 on `success-soft`, the pair ADR-035 left as a
tested exception. Every green in light is a little darker; dark is unchanged. ADR-031 D20 records it.

## 2026-09-27 — Themes get extension tokens, data-slot hooks and an optional portal-tributario sheet

srtm-ui's `portal-tributario` theme, the look of an online municipal tax portal that it built on ADR-034 without
forking `@wasichai/ui`, moves into the library with wasichai-ui's next release (cut by release-please). `theme.css`
gains ten extension tokens, set in light and in dark: alert backgrounds and a fourth alert tone (`success-soft`,
`danger-soft`, `notice`, `notice-soft`), `link`, `focus`, `table-head`, `table-stripe`, `line` and `map-selected`,
so a theme now sets 28 tokens; an app theme written before inherits light's values for the new ten until it sets
them. `--radius` becomes a theme variable, so `rounded` follows a theme as `--font-sans` and the other radii do.
`Button`, `Input`, `Textarea`, `SelectTrigger`, `Table`, `Th`, `Td`, `Badge` and `Tabs` carry `data-slot` hooks with
shadcn's names (`Button` also `data-variant` and `data-size`), a styling contract that light and dark leave alone.
The theme is optional: an app imports `@wasichai/ui/themes/portal-tributario.css` after `theme.css` and lists
`PORTAL_TRIBUTARIO_THEME` from `@wasichai/core` in `config.themes`. The sheet styles only the library's own
components; the brand bar, the tree menu, the chevron steps and the title band stay in srtm-ui. The `index.html`
boot script now maps every theme id the app offers to its color scheme. In light and dark the one visible change
is a soft red behind `@wasichai/documents`' error messages, whose `bg-danger-soft` generated nothing until now
(ADR-031 D19). Light success text on its soft background stays below AA, a tested exception left to a follow-up.
ADR-035 records the decision and amends ADR-034.

## 2026-09-26 — wasichai-ui v0.1.0 released

The first release of the npm packages is out: release-please tagged `v0.1.0` in wasichai-ui and its `publish.yml`
pushed the eleven public `@wasichai/*` packages to `npm.pkg.github.com`. Its `"release-as"` pin is gone too.

## 2026-09-26 — v0.1.0 released

The first release of the Maven libraries is out: release-please tagged `v0.1.0` and `publish.yml` pushed the
libraries to GitHub Packages. The `"release-as": "0.1.0"` pin is gone, so the next version follows the commits.
`RELEASE_PLEASE_TOKEN` is an organization secret; the organization caps fine-grained PATs at 366 days.

## 2026-09-26 — Samples and local infrastructure move to their own repositories

Each sample is now a repository of its own in the wasichai organization, holding its server and its web together:
simple-sample, documents-sample, gis-sample (with the Perené model) and full-sample (with the Playwright e2e, now
against a server of the same repository, and the route-parity snapshot). They build against the published
libraries by default and pick up sibling wasichai and wasichai-ui checkouts on their own (a Gradle composite build,
`yarn link:local`). The docker compose setup moved to wasichai-infrastructure. wasichai states what an app needs
(PostgreSQL 18, PostGIS 3.6 for wasichai-gis, GeoServer optional) and assumes nothing about how it runs: GeoServer's
datastore host now defaults to `localhost` (ADR-031 D17). The `wasichai.sample-app` convention plugin is gone,
wasichai-ui is packages and tooling only, and `WASICHAI_REPO_TOKEN` is no longer needed. ADR-033 records the
decision. wasichai's integration run is 394 tests; the 16 sample smoke tests run in the sample repositories.

## 2026-09-26 — Chawpi becomes wasichai, in two repositories

The platform is renamed wasichai and lives in the `wasichai` GitHub organization: the Gradle libraries, the sample
servers and every doc in `wasichai/wasichai`, the npm packages and the sample webs in `wasichai/wasichai-ui`. Kotlin
packages, types, Maven coordinates, configuration keys, environment variables, the npm scope (`@wasichai/*`, equal to
the organization, as GitHub Packages requires), the React API (`WasichaiApp`, `WasichaiModule`, …) and the defaults
(schema, database, seed user, issuer) all say wasichai; tables, routes and behaviour are unchanged. Each repository
now has its own CI, its own release-please and its own version, both starting at 0.1.0, and the full-sample e2e runs
the web against a server built from the backend repository. ADR-032 records the decision and amends ADR-029; entries
below this one keep the old names.

## 2026-09-25 — The npm packages are published under `@hneyra`

GitHub Packages only accepts an npm package whose scope matches the repository owner, and the `chawpi` organization
name is taken, so the frontend packages moved from `@chawpi/*` to `@hneyra/*`: `@hneyra/ui`, `@hneyra/core`, one
package per module and `@hneyra/testing`. Every import, alias, Tailwind `@source` path, sample web, release script,
the `.npmrc` line and the publish workflow follow. The product, the Maven group `chawpi`, the Kotlin packages and
the `chawpi-*` artifacts are unchanged. Earlier entries, plans and ADR text keep the old scope; ADR-029 has an
addendum.

## 2026-09-25 — The libraries are documented, guarded and ready to publish

Every module now has a page saying what it adds, how to switch it on and off, which properties and routes it owns
and what happens without it, and a guide walks from a core-only app to one with every module. The decisions the
split took along the way are ADRs: libraries and starters (ADR-024), the frontend registry (ADR-028), one repository
and one version (ADR-029), the rename (ADR-030), and the short list of places where chawpi deliberately behaves
differently from the original (ADR-031). Everything else behaves as it did.

CI now builds and tests everything on every pull request: build-logic, every library, the integration tests on
real containers, every frontend package and sample web, the Perené model, and a headless Playwright smoke of the
full sample. Before anything is published, two guards check that exactly the twenty Maven artifacts and eleven npm
packages would go out, and that each npm package points at its own release. tiptap is pinned, so a frozen document
cannot change under a new editor version.

Library classes keep their `@Service` and `@Component` annotations although nothing component-scans them: the
kotlin-spring plugin opens only annotated classes, and without it a `@Transactional` service is final and its proxy
fails at start-up (ADR-024). The cleanup that planned to remove them was dropped. The last check ran everything
again: 94 core and 300 library integration tests in 22 suites, 16 across the four sample servers, the full-sample
smoke in a browser, and an app outside the repository compiled against the locally published starters and
type-checked against the packed npm packages. compose's PostGIS host port is now `CHAWPI_PG_PORT` (default 5432).

**Open items.** A handful of points from earlier phase ledgers stay open rather than fixed. The outside-the-repo
consumer check still runs by hand, not from a script in `publish.yml` or elsewhere, so BOM resolution and a compile
against the published artifacts are not reproduced in CI. Schema parity is proved on P3's full test app, not on
full-sample; full-sample applies the same starters and the same migrations, so the proof carries over. The
full-sample Playwright smoke leaves its `e2e…` object, workflow and document type in whatever database it runs
against. The absent-module probes in simple-sample and gis-sample cover only some routes, not the full surface. The
`chawpi-test-wipe` advisory lock in `ChawpiTestDatabase.kt` is redundant now that a suite lock already serializes the
two suites sharing one external database. AdminService stays unsplit at 550 lines — a ruling recorded only in the P7
plan until this entry. MULTI* geometry still cannot be saved from the UI; that stays backlog. And two paragraphs up,
"the integration tests on real containers" and the full-sample smoke describe CI jobs that are written and reviewed
but have not yet run on GitHub Actions: their first green run there, not this entry, is the proof.

## 2026-09-25 — Four sample apps

`examples/` holds four runnable apps, each a Spring Boot server built only from the starters and the BOM and a Vite
web built only from the `@chawpi/*` packages it needs. `simple-sample` is core alone on plain PostgreSQL, and proves
an app needs neither PostGIS nor any module. `documents-sample` adds documents and automation, which meet only
through automation's optional `DocumentIssuer` port. `gis-sample` is core and gis on PostGIS, with `perene/`, a real
cadastre model of 13 objects, 11 of them spatial, in EPSG:32718. `full-sample` has every module: it is the original
app assembled from the libraries, and all 95 of the original's routes answer on it, no more and no fewer. A headless
Playwright smoke logs in, draws a record on the map, issues a document and applies a transition. Samples are never
published, and each uses its own database.

## 2026-09-25 — The original's API tests run against the libraries

All twenty of the original app's API integration tests now run against apps assembled from the chawpi starters: a
full app with every module, and a core-only app on plain PostgreSQL that proves the geometry routes are simply
absent. Each module is also booted alone next to its optional neighbours' absence, and the final schema is compared
table by table, column by column and constraint by constraint with the original's.

22 suites, 94 core and 300 library integration tests, all green. The schema comparison covers 464 facts (19 tables,
167 columns, 225 constraints and 53 indexes) and finds no difference in either direction. Two suites pointed at one
external database now take turns through a suite lock instead of wiping each other's data.

## 2026-09-25 — The frontend modules become packages

The screens of every optional module left `@chawpi/core` for a package of their own: `@chawpi/views`, `forms`,
`pages`, `workflow`, `automation`, `documents`, `gis` and `agent`. Each registers its routes, sidebar entries,
renderers and strings with the registry, and 224 translation keys moved out of core into the module that uses them
(ADR-028). MapLibre, xyflow, tiptap and dnd-kit now load only when someone opens the screen that needs them -- the
builder pages that pull them in are reachable only as lazy routes. Issuing a document now refreshes the record's
history at once, which the original never did (ADR-031 D15). 669 frontend tests pass.

## 2026-09-25 — The frontend becomes a set of packages

`@chawpi/ui`, `@chawpi/core` and `@chawpi/testing` replace the one Vite app. An app renders `<ChawpiApp>` with a
config and a list of modules, and a registry merges what the modules contribute, refusing a clash at start-up
rather than drawing a broken screen (ADR-028). No URL is written by hand any more: links come from the registry,
the API base and storage prefix are configuration, and the history no longer imports documents to draw an issue.
A `401` in the middle of a session now signs the user out instead of leaving a signed-in-looking page whose every
call fails (ADR-031 D11). 284 tests pass.

## 2026-09-25 — A link answers to the same rules as the record

The one deliberate behaviour change against the original in the library split. Linking or unlinking two
records now checks both the way the record api does -- same organization, and only your own under
`own_records_only` -- and answers `404` otherwise instead of quietly succeeding. Each link or unlink
shows up as an `UPDATE` in both records' histories. The history's "after" is now the record as stored,
so a field the editor could not write no longer looks cleared. ADR-0025 records both.

## 2026-09-25 — Every module becomes a library

Views, forms, pages, workflow, automation, documents, gis and agent each moved into a library of their own, with
their own auto-configuration, `chawpi.<module>.enabled` switch and Flyway migrations. Each has a thin Spring Boot
starter, and `chawpi-bom` lines up all nineteen published artifacts (ADR-024). None of them is known to the core:
they plug in through the SPIs of ADR-025, so an app that leaves gis out runs on plain PostgreSQL and its geometry
routes simply do not exist (ADR-027). The GEOMETRY field type, the bbox query and the MAP page component all arrive
from chawpi-gis now, and the resulting `custom_fields` table is column for column and CHECK for CHECK the original's.

The agent library no longer picks a model provider; its starter does, and it picks the original's (ADR-031 D7).
265 unit tests pass across the modules, and every one of the original's 49 module routes answers at the same URL.

## 2026-09-25 — The core becomes a library

`chawpi-core` now stands on its own: identity, metadata, dynamic data, audit and admin, wired by
Spring Boot auto-configuration instead of component scanning, and extended through SPIs a module
declares beans against rather than one the core imports by name (ADR-025). Migrations run one Flyway
per module, each with its own history table, so a module's tables appear only when the module does
(ADR-026). Geometry is the first thing meant to arrive through that door -- sketched, not built yet
(ADR-027).

The core now runs end to end: 85 API integration tests against plain PostgreSQL 18 with no PostGIS,
including a test-only field type that proves the SPI.

## 2026-09-25 — Chawpi starts from sapgis

The whole of sapgis moves here to become a set of libraries: a Spring Boot starter per module and an
npm package per frontend module, so an app gets the platform by adding dependencies instead of
forking it. Nothing changes in behaviour. Entries below this one are sapgis history, kept as written.

## 2026-09-22 — A document prints

An issued document had exactly one way out of the app: a dialog. Now `/documents/:id/print` opens
it as its own page -- no sidebar, an A4 sheet, a button that calls `window.print()`. That is the
whole feature. The browser turns the sheet into a PDF; nothing in sapgis draws one, because the
only other renderer that could is `DocumentView`, and a second one in Kotlin would drift from it
the first time someone changed a mark or a node type.

An archived document prints a banner that says so, in a background color forced through with
`print-color-adjust: exact` -- browsers drop backgrounds on print by default, and a document
handed out as evidence must never look valid on paper because a checkbox in a print dialog was
off. The route sits behind the same auth check as the rest of the app, pulled into a small
`AuthGate` so the print page (no sidebar) and every other authed route (sidebar) share one
`useAuth()` + redirect instead of two.

## 2026-09-21 — The automation queue stops dying of its own timer

Issuing a document on reaching a state worked in tests and never once worked in the running
application. The reason was older than documents and had nothing to do with them: `AutomationDrain`
polled with `Flux.interval`, which has no backpressure. After about thirty-six ticks the source
gave up -- *"interval doesn't support small downstream requests that replenish slower than the
ticks"* -- and because `.subscribe()` carried no error handler, the overflow went to Reactor's
`onErrorDropped`, where nobody reads it.

Dying was the cheap part. Dying **cancelled the batch in flight**: the run it had already claimed
was left `RUNNING`, its own attempt to write `FAILED` cancelled with it, and since `concatMap` runs
one batch at a time the tenant's whole queue stayed dead until the next restart -- which bought
exactly one more batch. That is why a control `UPDATE_FIELD` automation hung identically to a
`GENERATE_DOCUMENT` one: the action was never the problem.

The integration tests never saw it because they call `drainOnce` directly from `runBlocking`. Only
the production wiring -- a timer feeding `concatMap` -- has a source that can overflow, so the seam
that was broken was the one nothing drove.

`onBackpressureDrop` is the fix: a dropped tick costs nothing, because the next one looks at the
same queue. The loop is now a small `internal` function so a test can drive it with a body too slow
to keep up -- one-millisecond ticks against a ten-millisecond batch reproduces sixty seconds of the
mismatch per second, and without the fix it fails on the real `OverflowException`.

**Still open**: nothing reclaims a run orphaned in `RUNNING` by a crash or a deploy. The queue no
longer orphans them on its own, but a killed process still can.

## 2026-09-20 — A state issues a document, and the history says so

Reaching a workflow state now issues a document. That needed no new machinery: `STATE_ENTERED` was
already a first-class automation trigger, so this is one more `ActionType` --
`GENERATE_DOCUMENT` with a `documentType` -- on a queue that already ran, retried nothing, and
recorded every run. The type is checked against the object when the rule is saved, not when it
fires, and nobody is named as the issuer: a queued run has no user behind it (ADR-016), so the
document says the platform issued it.

Automation reaches documents through a **port**, `Documents`, implemented by an adapter on the
documents side -- the same shape as `data/WorkflowStates`. The first cut of this reached straight
into `DocumentTypeRepository`, which CLAUDE.md forbids outright, and it came from the brief rather
than from the implementer.

Every issue is now a history entry that links to the document. The audit log predates documents --
three operations, a CHECK in SQL naming them, and no entry carrying a link of any kind -- so this
widened that contract end to end: a fourth operation `ISSUE`, a nullable `document_id` with
`ON DELETE SET NULL` because an audit entry is a fact and must not vanish when what it names does,
and a body in the timeline, which until now was drawn only for `UPDATE`.

## 2026-09-20 — A document is frozen when it is issued

An admin writes a document template once -- free text with the object's fields dropped into the
running prose, related records as tables, and platform values like the date -- and a record issues
it. Each issue takes a correlative, `SGTM-2026-001`, and freezes a copy: the values, the resolved
platform values, the related rows, **and the template as it was**. Editing a type never rewrites
what it already issued, which is the whole difference between a copy and a reference.

The template is the editor's node tree, not HTML. Nothing here renders HTML it was handed and there
is no sanitiser among the dependencies; the client walks the tree to React elements and the server
only reads it to check what it names. Tiptap is the one new dependency, and its document model *is*
the stored format.

The sigla is unique per organization rather than per object, because the counter runs per type: two
types sharing one would each issue their own `SGTM-2026-001` and the number would stop naming a
document. The counter is a table, not a sequence -- a sequence does not roll back, so a failed issue
would leave a hole in a correlative someone has to explain. "The last one prevails" is a partial
unique index, not a rule in a service.

Two defects came out of one concurrency test, neither of which a serial test could have seen.
`issueAsUser` called `issue` on itself, so Spring's proxy never ran and there was no transaction at
all: the advisory lock was taken and let go in the same breath and the counter handed numbers to
work that then failed. And ten issues of one type on one record fought over the one-valid index, so
a double-click on *Issue* was an error rather than what the admin meant. Ten at once now give
001..010, nine archived and one valid.

Field permissions do not apply to an issued document: whoever may see it sees all of it. That
departs from every other read in this platform and is written down in ADR-023, not in a comment.

## 2026-09-19 — A form built by dragging the object's own fields

`FORM` was already a dynamic form: its `fields` list names the object's columns and the renderer
draws them. What was missing was a way to build that list by dragging — the names were typed
comma-separated into an input. And a typed name cannot be selected, so it cannot carry properties
of its own, which is what settled the design: a placed field had to be a node.

`DYNAMIC_FORM` and `FIELD` join the catalogue as a pair with the same shape as `TABS`/`TAB` — one
holds only the other, and the other lives nowhere else, refused on both sides of the wire. A `FIELD`
carries `field`, `visible` and `editable`, the last two nullable so that null means "whatever the
object says": a field that later turns read-only turns read-only on every page that never had an
opinion. A placement may take away what the object grants and never add to it, so `editable: true`
on a read-only field is refused and the inspector does not offer it at all. The same field twice on
one form is refused; two forms on one page may each hold it, because they are two forms.

The palette stacks its items one per row and splits in two tabs: the component types, and the
object's own fields, geometry included. A field drags as `field:<name>` — its own branch in
`applyDrop` and in the drag label, because anything that is not `palette:` falls through to the move
branch, where it would evaporate without a word.

One trap worth recording: `firstForm` returned only on `FORM`, so a page whose only form was dynamic
would have had no submission owner — every form read-only, no save button anywhere, with the suite
green because nothing asked. It now recognises both.

## 2026-09-19 — The canvas draws tabs, and a region can split in two

The builder showed a `TABS` node as a box with every tab's contents stacked at once, so an admin
edited a shape the record page never produces. The canvas now draws a real strip, one tab open at a
time, forked from `components/ui/tabs.tsx` rather than reusing it — that one owns its open tab in
private state and hover has to drive this one from outside. A closed tab genuinely has no drop
zones, which is the mechanism, not a side effect: dnd-kit only knows droppables that are mounted.

Hover-to-open is wired but **does not work yet**, and the reason is measured rather than argued. A
tab title registers a `tab:` droppable and the hover decision is a pure function (`openTabs.ts`)
because jsdom cannot drag — but in a browser the pointer resting on a title never resolves to it.
Dumping dnd-kit's own collision inputs mid-drag shows why: a title's measured rect has the right
`left` and `right` and a `top` offset by about 400px, the builder's scroll container. So
`pointerWithin`, which tests viewport pointer coordinates against those rects, can never match one;
`rectIntersection` survives the same offset only because both sides carry it and it cancels. Two
attempts at a collision rule and a forced `MeasuringStrategy.Always` all failed against this, and
each was reverted rather than shipped. Aligning the two coordinate spaces is the actual fix and is
not yet written. Until it is, a component reaches a closed tab by clicking the tab first.

`REGION.layout` had been end to end since the template work — the type carried it, the server kept
it, the payload saved it and the renderer drew it — but nothing in the editor could set it and the
canvas drew one flat column, so a two-column region would have rendered in two and edited in one. A
region is now selectable, and only that: still never draggable, never deletable. Reversing
"regions are not selectable" reopened a hole that decision had closed, so there are two defences —
the inspector hides the bin, the title and the region's own column, and `removeNode` refuses `PAGE`
and `REGION` however the ask arrives.

`main-and-left-sidebar` joins the catalogue beside its right-hand twin. Every sentence and
assertion that pinned the catalogue at nine is now count-free rather than bumped to ten.

## 2026-09-19 — A page has a template

A page's tree stayed free at every level, so a blank detail page suggested nothing: no starting
point, no shared vocabulary between objects. `PageDefinition` now holds one root, `page`, always a
`PAGE` node holding one `REGION` child per region its `template` declares — a nine-entry catalogue
(`PageTemplate.kt`), code, not a table, on a 12-column grid, with a shared region vocabulary
(`HEADER`, `MAIN`, `LEFT`, `CENTER`, `RIGHT`) so `MAIN` never needs a new home when the template
changes. The scaffold is top-level only: inside a region the tree is exactly the free one ADR-021
built. The server validates that a page's regions equal its template's, in order — no drop, drag or
handwritten payload can add, remove, rename or reorder one (ADR-022, which amends ADR-021 rather than
editing it). `MAX_DEPTH` rose from 10 to 12 so the free part of the tree keeps its original ten. The
`layout` column leaves `sapgis.pages`; the template's spans replace it. `GET
/api/metadata/page-templates` publishes the catalogue.

Changing template is a client-side operation: the builder relocates a dying region's children and
sends an already-valid tree, so the server never learns what an orphan is and stays a pure validator.
That is a known trade, not an oversight — a client that discarded a dying region's children instead
of moving them would produce a payload the server accepts just as happily; there is no server-side
check that can catch it, by design (ADR-022).

`V11__a_page_has_a_template.sql` **deletes every stored page and regenerates from the derived
default**; it does not migrate them. `sapgis.forms` and `sapgis.views` are untouched by this
migration. One loss is worth naming on its own: a `FORM` component that pointed at a saved, named
form loses that link when its page is regenerated. The form row survives — nothing here touches
`sapgis.forms` — but no page points at it until an administrator opens the new page and picks it
again.

## 2026-09-19 — The page tree gets a canvas

The page builder used to be a flat, per-row form: one row per component, no way to see or build the
tree ADR-021 gave the model. It is a drag-and-drop canvas now — a palette of component types, a
canvas that renders the tree, and an inspector for the selected node — built on `pageTree.ts`, the
tree operations (`insert`, `remove`, `move`, `canDrop`, `accepts`, `depthOf`, `countOf`) extracted
pure and tested with no React in them. Its bounds mirror the server's exactly (depth 10, 200
components), so the canvas refuses at the cursor what the server would refuse at the request. Each
leaf draws from `ComponentMock`, a single switch over seven types that renders from metadata the
builder already has loaded — the object's real field labels, the real relationship label — with no
fetch, no map mount and no interactive control, because a mock lives inside a draggable node and a
real control would swallow the drag. `PageBuilderPage` is rebuilt on the three panes; the old
form-based editor, and the container-safety scaffolding a stop-gap had put around it, are gone.

- **A drop zone's id carries its column, not just a position**: `slot:<path>:<column>`. A path alone
  cannot tell a two-column container's left slot from its right one, and without the column encoded
  in the id, every drop or move kept whatever column the node already had — the entire point of a
  per-container layout, unusable.
- **The `DndContext` spans the palette and the canvas, not just the canvas.** It briefly lived inside
  Canvas, which left every palette item registering as draggable against dnd-kit's default context —
  real aria attributes, no sensors behind them. Nothing could be dragged out of the palette, and a
  keyboard user was told to press space and nothing happened.
- **`PointerSensor` carries `activationConstraint: { distance: 8 }`.** Without it, dnd-kit counted
  every `pointerdown` as a completed drag and swallowed the click that followed, so a canvas node
  could never be selected by mouse.
- **The editor refuses nothing it used to allow, and gains what the flat editor never could**:
  containers, nesting, per-container columns, and the `ACTION` component.

## 2026-09-19 — A page's components become a tree

A page's components were a flat list, tabbed by giving matching ones the same `tab` string and
grouping them at render time. That could not say "a section of three fields, above a map, inside the
second of four tabs" — there was no container to place. Components now form a free tree: `TABS`,
`TAB` and `SECTION` hold children, to any depth, and each container owns its own column layout
(ADR-021). `pageTabs.ts`, which grouped by equal strings, is deleted — a `TABS` node is explicit now.
`V10__a_page_is_a_tree.sql` migrates every stored page once; there is no reading the old shape
afterward.

- **Two defects, both pre-existing, fixed because this work touches exactly the code that carries
  them.** `PageService.toRequest()` mapped seven of the page component's eight fields and silently
  dropped `tab`, so a `PUT /api/pages/{name}` that omitted `definition` — a plain rename — revalidated
  the stored page through it and untabbed the whole thing. And `MAP.geometry`, which `PageRenderer`
  had always read and the frontend type had always declared, did not exist on the Kotlin
  `PageComponent`: it was dropped on write and absent on read, so a `MAP` has always drawn every
  geometry an object has, never the one it was told to.
- **A page with two `FORM` components used to render two "Guardar" buttons, one of which silently did
  nothing.** Only the first form in document order was ever wired to save. Now only that first form
  renders a save button at all; every other one renders read-only. `DynamicForm` gained an optional
  `readOnly` prop for this.
- **A new `ACTION` component** fires a named workflow transition or navigates to an object's record
  list or an external url. Validating a transition needs the object's workflow, so the `WorkflowStates`
  port gains `transitionNames`; pages check against it, the record path still never asks.
- **V10 changes how one kind of page looks.** A page where some components carried a `tab` and others
  did not used to render the untabbed ones as a tab of their own, labelled "Página", wherever the
  first untabbed component happened to appear. They now sit at the page root, above the strip — the
  reading a tree makes available and the flat model could not express. A page where every component
  was tabbed, or none was, migrates with no visible change.
- Guard rails, not design limits: a `definition` nests at most 10 deep and holds at most 200
  components. Neither is reachable by dragging; both exist for a page typed or generated by hand.

## 2026-09-18 — The caller can ask what they may do

`GET /api/auth/me/permissions` lists, for every object the caller may read, the record actions they
hold on it (ADR-020). GIS-XP, the end-user runtime, uses it to hide the create, edit and delete
actions a person would only be refused. It reuses the same permission queries the services check,
and grants nothing by itself: every write is still checked where it happens.

## 2026-09-19 — A record's detail page comes in tabs

Everything a record had to say was stacked on one page: the form, the map, every related list, the
workflow panel and the whole audit trail, all mounted and all fetching at once.

- A page component may name a `tab`. Components sharing one are grouped behind a strip, in the order
  the tabs first appear. **A page where nobody named a tab renders exactly as it did**, so the pages
  stored before this are untouched — and the renderer's existing tests passed unchanged.
- The generated page now comes in four: Detalles (the form, and the workflow panel, because acting on
  a record's state is something you do while looking at it), Mapa when the object has geometry,
  Relacionados, and Historial. It is single-column now: the strip is the layout.
- **A tab nobody opened does not exist.** The related list, the history and the workflow panel each
  fetch when they mount, so an unopened tab must not mount — a detail page now asks for four things
  instead of six, and only fetches a tab's contents when you open it.
- **A tab you opened stays.** It is hidden, not thrown away, so what you typed into the form is still
  there when you come back. The map keeps its canvas across that, which is why `MapView` grew a
  `ResizeObserver` — it was trusting a size it was only given once.
- Tabs are keys on the generated page (`DETAILS`, `MAP`, …) because the backend has no language; the
  client translates those and prints anything an administrator typed verbatim.
- The page builder gained a tab field per component, offering the ones the page already uses.

## 2026-09-18 — The leftovers of the geometry change

Two things ADR-019 left behind, both found by looking at the running system rather than the code.

- **A layer published before ADR-019 was invisible to the application.** It is named after the table
  alone, so nothing matched it, and it sat in GeoServer serving a table that now has two geometry
  columns — with GeoServer choosing between them on its own. One such layer is now reported as the
  object's first geometry being published, and publishing that geometry retires it, so republishing
  normalises instead of leaving two layers for one thing. The naming rule moved to `GeoServerLayers`,
  where it can be unit-tested; GeoServer itself stays out of the suite.
- **The WMS preview never worked in the browser.** The layers screen fetches tiles straight from
  GeoServer, which is a different origin than the dev server, and the compose image had CORS off.
  `CORS_ENABLED` is on now, for local development only.

## 2026-09-18 — The platform's columns fold away, and relationships show up where they are used

The object editor showed nine permanent rows of system fields in a table about the object's own
fields, and said nothing at all about the relationships the object takes part in — those lived on a
flat, organization-wide page.

- The system fields fold into one row at the top of the fields table, closed by default, with the
  count on the trigger and `aria-expanded`/`aria-controls` wired to the rows they open. The hint
  moved inside, because it explains what was just opened.
- A «Relationships» card lists what the object takes part in, from either side, saying which end you
  are standing on and whether the column that backs it is here or on the other object.
- **A relationship's labels can be edited at last.** `PUT /api/relationships/{name}` is new: nothing
  about a relationship was editable before, at any layer — no route, no service method, no repository
  update, not even an `updated_at`. The label and its inverse are what each side of a record page
  reads, so being unable to fix a typo meant deleting the relationship and its column.
- Reshaping one — type, source or target — is refused with `400` and the reason: the column or join
  table would have to move and the stored links cannot follow.
- A relationship can be created from the object editor, with that object as the source, and the form
  says where the column will land.
- The column a relationship owns is marked in the fields table and its delete button is disabled. The
  server already refused it with a `409`; offering the button was the lie.

## 2026-09-18 — A geometry is a field, so an object can have more than one

Geometry was a property of the object, materialised as one column called `geom`. A parcel could not
carry its plot and its access point at once. The database had been ready the whole time — the check
on `custom_fields.type` already admitted `GEOMETRY` — and two Kotlin refusals were what stood in the
way (ADR-019).

- A geometry is now a Custom Field of type `GEOMETRY` with its own shape, CRS and dimension, stored
  on the field row the way enum options and relation targets already were. `custom_objects` loses its
  three geometry columns, so there is one place to read what a record carries.
- `V9` moves metadata and no data: the column was already called `geom`, so it becomes a field
  pointing at it. It records `dimension` as 2 whatever the object claimed, because 2 is what the
  column is; from here on the declared dimension is honoured and a 3D field gets `PointZ`.
- Every geometry field gets its own typed column and its own GIST index. `SqlIdentifier.indexName`
  truncates past Postgres's 63 characters and ends on a hash, because a silent truncation collides.
- A geometry can now be added to an object that already exists, which was impossible before.
- Records carry `geometries`, a map beside `attributes`. One left out of the map is left alone, one
  sent as `null` is cleared, and reading lists them all so a missing key never means two things.
- `?geometry=` names the geometry a `bbox` filters and the one a FeatureCollection carries. A `bbox`
  on a flat object is now a `400`; it used to be dropped in silence and answered `200`.
- The record form draws each geometry where the form's author put it, so a geometry can finally live
  inside a section instead of always trailing the form.
- A layer is one geometry of one object, `<table>__<column>`, and the GeoServer feature type is a JDBC
  virtual table that names the column — with two, GeoServer used to pick one in silence. Layers
  published before this keep the old name and should be republished.
- Field-level permissions now cover a geometry, because it is a field: one a role may not write is
  refused and one it may not read does not come back. Geometry had no field security at all before.
- `geom` stops being a reserved system column: it is a name the user picks now.

## 2026-09-18 — The platform's own columns, on screen instead of behind a 400

The field editor listed only the fields the administrator had created, so a record appeared to carry
two columns when it carried eight, and the nine names the platform reserves announced themselves only
as a `400` after pressing Create.

- `GET /api/metadata/system-fields` publishes them: `{ name, type, scope }`, where `scope` says
  whether the column is on every table, only with geometry, only once a workflow is attached, or
  reserved without existing at all (`version`, for optimistic locking that does not exist yet).
- `SqlIdentifier.SYSTEM_COLUMNS` is now derived from that one declaration rather than being a second
  list beside it, so the published set and the refused set cannot drift.
- The object editor lists them under the fields it owns, muted, with no label input, no checkboxes
  and no delete button. `geom` reads as a system column on an object with geometry and as a reserved
  name on one without.
- Typing a name the platform owns, or one another field already has, is refused inline while it is
  being typed, in both the object editor and the object builder. SQL keywords are deliberately not
  mirrored in the client: copying that list is the duplication this change removes.
- An integration test posts every published name and expects a `400` for each, so the screen cannot
  promise a name the server rejects.

## 2026-09-18 — Workflows are drawn, not filled in

A workflow definition is a directed graph, and the editor was two lists of form rows with a
read-only text summary at the bottom. Reading a seven-state flow meant drawing it on paper (ADR-018).

- `/automation/workflows` is now a canvas. States are dragged, a transition is made by dragging from
  one state to another, and a panel on the right edits whatever is selected. The three form cards are
  gone.
- State coordinates are stored: `x`/`y` are optional fields on each state inside the workflow's
  `jsonb` definition, so no migration was needed. A workflow saved before this change opens laid out
  breadth-first from its initial state, and the next save keeps where it was left.
- Dragging out of a FINAL state is refused on the canvas, naming the state, because the server
  refuses it too.
- The state list is sorted into reading order on save. The form editor ordered it with up/down
  buttons and that order is visible in the automation builder's state picker; arranging the diagram
  now does the same job.
- The rules that lived inside the form editor — one INITIAL state, a rename that drags its
  transitions, a delete that drops dangling ones — moved into `workflowGraph.ts` and are unit-tested
  there for the first time. Clearing a state's name used to lose the selection; it no longer does.
- xyflow does not render in jsdom, so canvas interaction is covered by a test double and verified in
  the browser instead. `@xyflow/react` is the one dependency this adds.

## 2026-09-18 — Object and field metadata become editable

Objects could be created and then never touched again. The `PUT` and `DELETE` endpoints existed but
the UI had no way to reach them, and `deleteObject` was unfinished underneath (ADR-017).

- A new editor at `/data/objects/:object/edit`: labels and description, a field table that adds,
  relabels, flags and drops fields, and a delete that only unlocks once the technical name is typed.
- `deleteObject` was leaving debris. It now unpublishes the GeoServer layer and drops the join tables
  of its relationships, which used to outlive the object; and it refuses with `409`, naming them,
  when another object has a `RELATION` field pointing at it. That case used to `DROP TABLE … CASCADE`
  — silently stripping the other object's foreign key — and then fail with a `500`.
- `deleteField` refuses a field a relationship owns, and a field an automation reads or writes,
  naming the rules. Losing a field breaks a rule only the next time it fires, long after the delete.
- Object names and field names and types are immutable, and now say so with a `400` instead of being
  quietly dropped from the request.
- `enabled` used to be stored and honoured by nothing. A disabled object is now read-only: its
  records stay readable, writes answer `409`. It is the reversible alternative to deleting.
- Two ports keep the boundaries: `gis` implements `ObjectRemovalListener`, `automation` implements
  `FieldUsage`. `metadata` still knows about neither.

## 2026-09-18 — Automations

Rules that run themselves: a trigger, some conditions, some actions, all metadata (ADR-016).

- `sapgis.automations` holds rules per object; `sapgis.automation_runs` is both the work queue and
  the log. Matching happens inside the write's transaction, the actions run off the request, so a
  slow webhook never delays a `PUT` and a broken rule never rolls back a user's write.
- Triggers cover creates, updates, deletes, a named transition and entering a state. Actions write a
  field, create a record on another object, or call a webhook. Values accept `{{field}}` templates.
- Every rule that matched leaves a run, including the ones that did not fire: a `SKIPPED` row names
  the condition that did not hold. "Why did nothing happen" has an answer in the UI.
- Two loop guards: a rule never answers its own writes, and every automation-caused change is one
  step deeper until `max-depth` stops the chain.
- Webhooks are checked on save and again before each call; a host resolving to a private address is
  refused, because an automation is the one place SAPGIS calls out on a user's say-so.
- Rules act as the platform, not as the user who triggered them, so a restricted user is exactly who
  they help instead of who they fail for.
- `RecordTransitioned` is gone: the `RecordChangeListener` port replaces the seam it was holding.

**Fixes worth remembering**
- R2DBC rejects a bound parameter the statement never names, so an `UPDATE` must not bind the columns
  it does not set.
- A webhook validated only at call time is validated too late: the admin who typed `localhost` finds
  out from a failed run instead of from the form.

## 2026-09-18 — The assistant moves to Embabel

The spec named Embabel as the agent runtime, so the hand-written tool loop was replaced by it
(ADR-015). The tool layer, the HTTP contract and every ADR-014 guarantee survived unchanged —
`AgentToolsTest` passed with its assertions untouched, which is the evidence that the security model
did not move, and five new tests drive the whole agent path with a stubbed model.

- `EmbabelGate` keeps SAPGIS bootable: Embabel's platform fails the context without a model, so with
  no API key every one of its autoconfigurations is excluded and the assistant reports itself
  unavailable, exactly as before.
- The assistant's model dropped from `claude-opus-5` to `claude-haiku-4-5`: Embabel 1.5.2's Anthropic
  catalogue does not know Opus 5.
- A user granted READ on single objects can now use the assistant. The old gate demanded a
  tenant-wide READ and refused them before the model was consulted — a hole left by the per-object
  permission work, not by Embabel.
- ADR-014's claim that dropping the Anthropic SDK would remove Jackson 2 was wrong and is corrected:
  Embabel brings Jackson 2 by five transitive routes of its own.

Verified live against the real API with the spec's own question — "¿cuántos predios comerciales de más
de 1.000 m²?" — answered correctly in five visible tool steps, including explaining that the one
commercial parcel has no area recorded rather than inventing one.

## 2026-09-18 — AI assistant (phase 11)

The last phase, and the one with the sharpest constraint: an assistant that answers questions about
a tenant's data without being able to see more than the person asking.

- Nine read-only tools, each calling a SAPGIS service — objects, definitions, record queries and
  counts, a record, relationships and related records, history, available transitions. No SQL, no
  repository, no database access of any kind (ADR-014).
- The agent runs as the caller. The model call is wrapped in `Dispatchers.IO` because the Anthropic
  SDK blocks and SAPGIS is WebFlux; the security context rides across that hop, asserted by a test
  rather than assumed.
- Object definitions come from the caller-filtered `definitionOf`, so a field hidden by field
  permissions is invisible to the agent too.
- **No write tools.** A tool that creates records would turn a sentence into a change, and the
  confirmation step that makes that safe does not exist yet.
- Answers carry the tools they were built from, and the assistant screen shows them, collapsed. An
  answer nobody can check is worse than no answer.
- Without `ANTHROPIC_API_KEY` the feature reports itself unavailable, asking answers 503 rather than
  500, and the rest of the platform is untouched — the rule GeoServer already follows.
- Model: `claude-opus-5` through the Anthropic Java SDK, thinking left on by default.

## 2026-09-18 — Audit history and workflows (phases 8 and 10)

**History (phase 8)**
- `GET /api/objects/{object}/records/{id}/history` and a `changes` list on every audit entry, diffed
  from the stored before and after states. Only fields that actually differ appear; a value that
  changed only in scale (`10` vs `10.0` out of jsonb) does not count as a change.
- Field permissions apply to the audit log too: a field the caller may not read never appears as a
  change or as a value. Without that the log would have been a way around phase 7.
- Reading a record's history is a read of its object, so a role granted READ on one object cannot
  read another's trail.

**Workflows (phase 10)**
- States and transitions, no engine. A workflow belongs to an object, has exactly one initial state,
  and its transitions name the roles that may take them.
- A record's state is a real column on its physical table (ADR-013), so views and filters can treat
  it as what it is. It is not a Custom Field, so no record payload can set it: a transition is the
  only way to move a record, and applying one from the wrong state answers 409.
- The transition listing reports every transition leaving the current state, including the ones the
  caller may not take and why, so the UI can explain a disabled button instead of hiding it.
- Every transition is written to the audit log, so workflow movement shows up in the history beside
  field changes.
- A `RecordTransitioned` event is published with no listeners yet — the seam automations attach to.
- Pages gained `HISTORY` and `WORKFLOW` components. A generated page ends with the record's history,
  and shows the workflow panel when the object actually has a workflow, so attaching one is visible
  without editing a layout.

**Also**
- The frontend now has a formatter: Prettier reading the repository `.editorconfig` (2-space indent,
  160 columns), wired into `yarn lint`. Kotlin already had ktlint; 8,700 lines of TypeScript were
  held together by convention alone.
- `WorkflowService` asked `identity` for role names through a new `RoleDirectory` service rather than
  reading `sapgis.roles` itself, closing a module-boundary shortcut.

**Fixes worth remembering**
- Two workflow tests timed out in a full suite and passed in isolation. A clean run on a quiet tree
  passed all 101: the failures were concurrent Gradle builds disrupting the test JVM, not a leak.

## 2026-09-18 — Security enforcement (phase 7)

Permissions stopped being a table and started being a rule the server applies.

- Users and roles are managed through the API, with the administration screens behind them.
  A user cannot delete or disable themselves and the `ADMIN` role cannot be deleted — the server
  refuses, it does not rely on the UI to hide the button.
- **Field permissions are a restriction, not a grant**: a role with no entry for a field keeps full
  access, and across several roles the permissive union wins. Unreadable fields never reach the
  response — they are not even selected — and unwritable ones come back `editable: false`. Writing
  one is rejected naming the field rather than silently dropped.
- **Record level**: a role marked `own_records_only` sees and edits only what its users created.
  A record they may not see answers 404, not 403, so existence does not leak.
- **Per-object permissions are now enforced.** The stored rules always had an `object_id`, but the
  check ignored it, so a grant meant for one object behaved as a tenant-wide grant of that action —
  while the permission matrix in the UI promised otherwise. A row naming an object now grants the
  action there only, a row without one grants it everywhere, and a check with no object in hand
  needs a tenant-wide row: one object's grant is not a platform grant.
- `GET /api/objects` returns the objects the caller may read rather than everything, since that list
  is what the whole UI hangs off.
- A required field the caller may not write now fails with a clear 403 instead of a NOT NULL 500.

**Fixes worth remembering**
- `PUT` on a record is a full replace, so enforcing field permissions would have blanked every field
  the caller could not write. Updates now apply the writable projection and leave the rest alone.
- Running integration tests against a persistent database leaks objects and their tables; 1200
  leftovers pushed the suite from two minutes to eleven and into timeouts. The database is recreated
  before a full run, and `docs/development` says so.

## 2026-09-17 — App Builder completed and GeoServer publishing (phase 9)

**Views and forms** finish App Builder, following the model Pages set: named metadata per object,
resolved to a default derived from the object when nothing is stored (ADR-012).
- A view is a list configuration — columns and order, exact-match filters, sort, page size — and one
  view per object can be the default the list opens with. The record list is driven by the selected
  view; sorting a column overrides it for the session without rewriting the stored definition.
- A form arranges fields into titled sections; a page's `FORM` component may name one instead of
  listing fields (`form` and `fields` are mutually exclusive).
- Both validate on write against the object's fields, so a bad layout fails at configuration time.
- V5 scopes both tables to the organization, as V4 did for pages.

**GeoServer (phase 9)**
- `POST /api/gis/layers/{object}` creates the workspace and PostGIS datastore when missing and
  publishes the object's physical table as a feature type. Layers are named after the physical
  table, so tenants cannot collide. Publishing is idempotent.
- `GET /api/gis/layers` reports every spatial object and whether it is published; `GET /api/gis/services`
  reports the WMS/WFS/WMTS endpoints. Nothing on a record or metadata path calls GeoServer, so the
  platform works with it down or disabled.
- The UI adds a Layers screen with publish, unpublish, copyable service URLs and a WMS preview;
  `MapView` gained a `wmsLayers` prop that diffs raster overlays under the GeoJSON layers.
- Verified against the live GeoServer 3.0.1: publishing through the API makes WFS return the real
  record and WMS render a PNG.

**Security administration UI (phase 7, frontend)**
- Users, Roles and a permission matrix (objects x actions, plus per-object field read/write), ready
  for the backend enforcement that follows.

**GeoServer 3.0.1 quirks worth remembering**
- A duplicate feature type answers 500, not 409, so idempotency needs an existence check first.
- Listing feature types of a missing datastore answers 500, not 404.
- Empty collections serialize as `""` rather than `[]`.
- Spring Boot 4 does not expose a `WebClient.Builder` bean with the WebFlux starter alone.

## 2026-09-17 — Dynamic pages (phase 6)

The record detail screen stopped being React code and became metadata.

- `Page` is metadata: a layout (`single-column`, `two-column`) and ordered components (`FORM`,
  `MAP`, `RELATED_LIST`, `TEXT`), each in a declared column, scoped to the organization and unique
  per object and kind.
- `GET /api/objects/{object}/pages/record-detail` always answers: the stored page, or one derived
  from the object's metadata and flagged `generated`. The client has one rendering path (ADR-011).
- Definitions are validated on write — unknown relationship, unknown field, a map on a flat object,
  blank text, or a column the layout does not have are all rejected at configuration time.
- UI: `PageRenderer` interprets the definition, and a Page Builder edits it — layout, components,
  order, per-component options — with Save turning a generated page into a stored one and Reset
  dropping back to the default. A visual drag-and-drop builder remains a later phase.
- The `pages` table from V1 was globally unique by name, which two tenants could not share; V4
  scopes it to the organization and adds the page kind.

**Fixes worth remembering**
- The paginated envelope type on the client was called `Page`, which collided with the page-layout
  type; it is now `Paged<T>`. The wire format did not change.

## 2026-09-17 — Relationships, organizations and full field CRUD

Closes the gaps left in phase 2 and delivers phase 5.

**Relationships (phase 5)**
- `Relationship` as first-class metadata for `MANY_TO_ONE`, `ONE_TO_ONE`, `ONE_TO_MANY` and
  `MANY_TO_MANY`. Creating one builds what it needs — a `RELATION` field with a real foreign key, or
  a join table — and deleting one removes it again.
- Related records read from either end of the relationship, paged like any other list.
- Link and unlink endpoints for many-to-many.
- UI: a Relationships page to create and inspect them, and related lists on every record detail,
  labelled with `label` from the source and `inverseLabel` from the target.

**Phase 2 gaps closed**
- Organization API: read and rename the current tenant, provision a new tenant with its first
  administrator, delete a tenant along with the tables it owns. No list-all endpoint, on purpose.
- `PUT` and `DELETE` for custom fields, applying DDL with the metadata: `NOT NULL`, unique
  constraints, replaced enum `CHECK`s, dropped columns.
- Permission actions centralised in `common/Actions`, plus `MANAGE_ORGANIZATION` (migration V3).

**Testing**
- Integration tests can now run against an already running database through `SAPGIS_TEST_DB_*`,
  because a remote docker daemon publishes container ports out of the test JVM's reach. 27 API tests
  green against PostGIS.

**Fixes worth remembering**
- Saving a record now invalidates related lists too: a relation field is a link, and both sides go
  stale.

## 2026-09-17 — Foundation, metadata and Vertical Slice #1

First working slice: an administrator creates a Custom Object and its records appear in a table, a
detail page and a map, with nothing written per object.

**Platform**
- Gradle 9.7.1 monorepo on the Java 25 toolchain, Kotlin 2.4.20, Spring Boot 4.1.1 WebFlux, version
  catalog, ktlint aligned with the repository `.editorconfig`.
- Docker Compose: PostgreSQL 18 + PostGIS 3.6 + pgvector 0.8.6 (custom image) and GeoServer 3.0.1.
- GitHub Actions: backend build with ktlint and unit tests plus container-backed integration tests;
  frontend typecheck, tests and build.

**Backend**
- Flyway schema for organizations, users, roles, permissions, custom objects and fields,
  relationships, views, pages, forms and the audit log, split across the `sapgis` and `app_data`
  schemas.
- Metadata API creating a Custom Object together with a real PostGIS table: typed columns, enum
  `CHECK` constraints, relation foreign keys, `geometry(<type>, <srid>)` and a GIST index.
- Dynamic record API with paging, sorting, search, equality filters and bbox queries, behind a
  `RecordStore` port; geometry crosses R2DBC as GeoJSON text.
- GeoJSON feature endpoints, audit log for every record write, RFC 7807 errors everywhere.
- Identity: BCrypt login issuing HS256 JWTs, resource-server security, tenancy resolved from the
  token.

**Frontend**
- React 19.3, Vite, Tailwind 4, shadcn-style primitives, react-router, TanStack Query, i18next
  (Spanish default, English available).
- `DynamicForm` and `DataTable` render any object from its metadata; zod schemas are built from field
  metadata at runtime.
- `MapView` (MapLibre) with feature selection, popups and fit-to-extent, and a `GeometryField` that
  draws Point, LineString and Polygon through Terra Draw.
- Object Builder, record list, create, two-column detail (form + map), map page and audit log.

**Fixes worth remembering**
- PostgreSQL 18 images want the data volume at `/var/lib/postgresql`, not `/var/lib/postgresql/data`.
- A remote Docker daemon resolves bind mounts on its own host, so database init scripts are baked
  into the image.
- The backend serves on 8090; 8080 is too often taken on development machines.
- MapLibre 6 resolves its worker from `import.meta.url`, which bundling breaks — the worker died
  silently and no GeoJSON source ever loaded until `setWorkerUrl` was set.
- `MapView` queues work until the style's source and layers exist: `isStyleLoaded()` can be true
  before the `load` handler has added them.

**Not in this slice** — relationships in the UI, page and form builders, field and record level
permissions, workflows, automation, AI agents, GDAL import, GeoServer layer publishing, Pulumi/k3s.
