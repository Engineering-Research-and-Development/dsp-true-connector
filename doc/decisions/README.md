# Architecture Decision Records

This directory captures architecturally significant decisions: choices that shape module structure, technology selection, protocols, or cross-cutting behavior. Per [AGENTS.md](../../AGENTS.md), such decisions require an ADR **before implementation**.

## Index

| ID                                                                       | Title | Status | Category |
|--------------------------------------------------------------------------|---|---|---|
| [D-ARC-001](architecture/D-ARC-001-multi-module-maven-structure.md)      | Multi-module Maven structure by protocol concern | Accepted | Architecture |
| [D-ARC-002](architecture/D-ARC-002-provider-consumer-spring-profiles.md) | Provider/consumer roles via Spring profiles | Accepted | Architecture |
| [D-ARC-003](architecture/D-ARC-003-no-login-proxy-in-keycloak-mode.md) | No connector-side login in Keycloak mode | Accepted | Architecture |
| [D-ARC-004](architecture/D-ARC-004-trusted-issuers-from-config-and-tenant-registry.md) | Trusted issuers come from configuration and the tenant registry | Accepted | Architecture |
| [D-ARC-005](architecture/D-ARC-005-internal-call-zone-with-in-memory-key.md) | Loopback calls use an /internal zone and a token signed with an in-memory key | Accepted | Architecture |
| [D-ARC-006](architecture/D-ARC-006-per-realm-role-allow-list-and-per-tenant-realm-credentials.md) | Per-realm role allow-list with tenant binding (per-tenant realm credentials part withdrawn) | Accepted | Architecture |
| [D-ARC-007](architecture/D-ARC-007-dcp-participant-context.md) | DCP participant context: one identity, route, key set and data partition per participant | Accepted | Architecture |
| [D-ARC-008](architecture/D-ARC-008-endpoint-zone-security.md) | Endpoint zone security: one chain, one token type and one verifier per URL zone, deny by default | Accepted | Architecture |
| [D-ARC-009](architecture/D-ARC-009-standalone-dcp-issuer-single-participant.md) | Standalone DCP Issuer uses one participant identity | Accepted | Architecture |
| [D-TEC-001](technical/D-TEC-001-mongodb-persistence.md)                  | MongoDB as the persistence layer | Accepted | Technical |
| [D-TEC-002](technical/D-TEC-002-testcontainers-integration-testing.md)   | Testcontainers for integration testing | Accepted | Technical |
| [D-TEC-003](technical/D-TEC-003-async-s3-multipart-upload.md)            | Asynchronous parallel S3 multipart upload | Accepted | Technical |
| [D-TEC-004](technical/D-TEC-004-keycloak-user-registration.md)           | Keycloak user registration via Admin REST API | Superseded | Technical |
| [D-TEC-005](technical/D-TEC-005-programmatic-startup-indexes.md)         | Programmatic startup index creation via MongoTemplate | Accepted | Technical |
| [D-TEC-006](technical/D-TEC-006-dbref-tenant-filter-mitigation.md)       | @DBRef tenant-filter limitation and service-layer mitigation | Accepted | Technical |
| [D-TEC-007](technical/D-TEC-007-s3-admin-key-http-push-temp-user.md)    | S3 admin key for HTTP-PUSH temporary user creation — accepted risk | Accepted | Technical |
| [D-TEC-008](technical/D-TEC-008-rustfs-s3-storage-backend.md)           | RustFS as the self-hosted S3 storage backend | Accepted | Technical |
| [D-TEC-009](technical/D-TEC-009-dashboard-metrics-api.md)                | Tenant-aware dashboard metrics API | Accepted | Technical |
| [D-TEC-010](technical/D-TEC-010-springdoc-openapi-documentation.md)      | Property-gated springdoc OpenAPI documentation | Accepted | Technical |
| [D-TEC-011](technical/D-TEC-011-per-run-ci-image-tags.md)               | Per-run image tags for integration test runs | Superseded | Technical |
| [D-TEC-012](technical/D-TEC-012-publish-test-tag-after-green-run.md)    | Move the `test` image tag only after a green integration test run | Accepted | Technical |
| [D-TEC-013](technical/D-TEC-013-issuer-admin-api-http-basic.md)       | HTTP Basic with configured users for the Issuer administration API | Accepted | Technical |
| [D-TEC-014](technical/D-TEC-014-credential-service-access-token-format.md) | Credential Service access tokens are holder-signed JWTs bound to the Verifier | Accepted | Technical |
| [D-TEC-015](../../dcp/doc/decisions/D-TEC-015-credential-delivery-token-forwarding.md) | Authenticate credential callbacks and forward the Holder access token | Accepted | Technical |
| [D-TEC-016](../../dcp/doc/decisions/deprecated/D-TEC-016-temporary-did-document-key-publication.md) | Temporary shared-key publication for path-routed DID documents | Superseded | Technical |
| [D-TEC-017](../../dcp/doc/decisions/D-TEC-017-fixed-mode-root-did-compatibility.md) | Fixed-mode root DID compatibility for path DIDs | Accepted | Technical |
| [D-TEC-017](../../dcp/doc/decisions/D-TEC-017-fixed-mode-root-did-compatibility.md) | Fixed-mode root DID compatibility for path DIDs | Accepted | Technical |

## Structure

```
decisions/
  architecture/   D-ARC-NNN — system structure, module boundaries, runtime topology
  technical/      D-TEC-NNN — technology choices, implementation strategies
  deprecated/     superseded ADRs (kept for history, status updated)
```

## How to Add an ADR

1. Copy [`template.md`](template.md) into the right category folder.
2. Name it `D-{ARC|TEC}-NNN-short-kebab-title.md` with the next free number in that category.
3. Fill in all sections — *Alternatives Considered* and *Consequences* are mandatory, not optional.
4. Open it for review in the same PR as (or before) the implementation.
5. Add a row to the index table above.
6. When a decision is superseded: set its `Status` to `Superseded`, fill `Superseded by`, move the file to `deprecated/`, and update the index.

ADRs created retroactively for pre-existing decisions carry a "Retroactively documented" note in their Metadata; their rationale is reconstructed from the codebase, CHANGELOG, and existing docs.
