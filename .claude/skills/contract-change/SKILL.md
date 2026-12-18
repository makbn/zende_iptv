---
name: contract-change
description: The required procedure for any change to the Momentum API contract (api/openapi.yaml) — new or changed endpoints, fields, enums, errors, paging — by any maintainer, backend or client. Use whenever a feature needs data the contract lacks, the backend reshapes an endpoint, or someone edits api/openapi.yaml.
---

# Changing the API contract

The spec is the only agreement between three people working in parallel. A change nobody else is
told about breaks someone's build next week.

1. **Design it in the spec first**, matching the file's conventions (`info.description`): SI units
   with the unit in the description, RFC 3339 UTC, opaque UUIDs (client-generated for idempotent
   creates via `PUT`), cursor pagination (`cursor`/`limit` → `nextCursor`), `Problem` errors,
   `operationId` in lowerCamelCase, a `tags` entry, `required` and `format`/`minimum`/`maximum`,
   `example`s. Reuse existing schemas before adding new ones.
2. **Prefer additive.** New endpoints, new optional fields, new enum values. Breaking (remove,
   rename, make required, tighten validation, change meaning or units) needs a compatibility plan —
   usually add the new field, keep the old one until every client reads the new one — written in
   the `sync/` entry and agreed by the other owners.
3. **Add a `sync/` entry** (copy `sync/_TEMPLATE.md`, kind `api`): list each operation/schema with
   `+`/`-`/`~`, set your platform `done` or `in-progress`, every platform that must react `pending`,
   the rest `n/a`. CI fails a PR that changes the spec without touching `sync/`.
4. **Regenerate**: `./generate-api.sh` (backend interfaces + Swift client). Android regenerates its
   client in `android/` once it exists. Commit generated client changes.
5. **Backend side**: a new operation does not compile until a controller implements it
   (`skipDefaultInterface`). If you are a client maintainer, the PR waits for the backend owner to
   implement on the same branch; build your client against the branch meanwhile. Do not stub a
   backend implementation outside your area unless the backend owner asked you to.
6. **Request review** from the affected owners (CODEOWNERS adds them for `api/`). Use the
   `contract-reviewer` agent on the diff before asking.
7. Validate locally when you can: `cd backend && ./gradlew openApiGenerate` (spec validation) and
   `ios/Tools/generate-api-client.sh --check`.
