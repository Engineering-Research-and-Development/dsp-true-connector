# Connector Tenant and DCP Participant Context

**Status:** Describes the behaviour merged in PR #476 (#444). #479 (I1) is implemented; sections marked **Target** describe planned alignment tracked in #480 (I2) and #481 (I3), under roadmap #397.

This note explains how the connector's tenant model relates to DCP participant contexts, and how both differ from the existing DSP tenant routing and connector management APIs.

## The identifiers are related, but not interchangeable

| Identifier | Source and purpose |
|---|---|
| Connector `tenantId` | `Tenant.id`. It is the key used by the connector tenant registry and the leading path segment on tenant-scoped routes. It is immutable, must match `^[a-zA-Z0-9-]+$` and must not be a reserved ID (see [Tenant ID rules](#tenant-id-rules)). |
| DCP participant context ID | An opaque, internal ID understood by the DCP SPI; DCP never interprets it. The connector adapter deliberately sets it to the same value as `Tenant.id`; there is no mapping table or transformation. It is **not** the DID: EDC likewise keeps the participant context ID separate from the participant identity, and describes it as "different from the stable DSP - dataspace ID or a DID". |
| DCP participant DID | The participant's global, verifiable identity: token `iss`/`sub`/`aud` and the DID document `id`. DCP v1.0.1 requires the Participant ID to be a DID. Derived from the configured DCP public host and the tenant ID: `did:web:<host>:<tenantId>`. For example, tenant `engineering-a` becomes `did:web:connector.example:engineering-a`. A host port is percent-encoded per the `did:web` method: `did:web:localhost%3A8081:engineering-a` resolves to `https://localhost:8081/engineering-a/did.json`, whereas `did:web:localhost:8081:engineering-a` would resolve to `https://localhost/8081/engineering-a/did.json`. |
| `Tenant.participantId` | The connector's DSP business identifier. Negotiation code reads it for DSP offer assigner/assignee values and it identifies the participant in catalogs. It is immutable after creation and unique. In `fixed` mode it is free-form. When `dcp.participant.resolver=path` (#479) it equals the tenant's DID: it defaults to the DID when omitted at creation, and a different value is rejected (HTTP 400). |

### Why `Tenant.participantId` should equal the DID

- DCP v1.0.1 (Identities): the Participant ID MUST be a DID, and the `iss` and `sub` of the Self-Issued ID Token MUST equal the participant's DID.
- DSP 2025-1 only requires `assigner`/`assignee` to be a "dataspace-specific unique identifier of the Agreement parties" and requires a `participantId` on the catalog; it does not require them to equal the authenticated identity. The version endpoint's `identifierType` (for example `did:web`) states which kind of identifier a participant uses.
- With DCP active, a DSP party named `urn:connector:engineering-a` cannot be tied to the DID that authenticated the call. Using the DID removes the ambiguity. Any stricter check of party fields against the authenticated DID is optional hardening beyond the specifications (#481).

### Current and target pairing

Current (before #479): a tenant may have `Tenant.id=engineering-a` and `Tenant.participantId=urn:connector:engineering-a`. DCP uses `engineering-a` as its participant context ID and builds the DID from that ID; DSP negotiation uses `urn:connector:engineering-a`. This pairing is not conformant when DCP authentication is on.

Path mode (#479): `Tenant.id=engineering-a`, participant context ID `engineering-a`, DID and `Tenant.participantId` both `did:web:connector.example:engineering-a`. If `participantId` is omitted at tenant creation it defaults to the DID; a different value is rejected. Existing tenants are re-keyed by the #448 migration, which also moves the seed files and CI configuration to DIDs. In `fixed` mode nothing changes.

## Tenant ID rules

The tenant ID is the DID path suffix, the participant context ID and the first URL segment, so it is constrained:

- Format: `TenantService` accepts only `^[a-zA-Z0-9-]+$` (a single URL-safe segment: no `:`, `/` or `%`, which would change the `did:web` path or need encoding). `did:web` paths are case-sensitive.
- Reserved: `internal`, `api`, `actuator`, `.well-known`, `connector`, `catalog`, `negotiations`, `transfers`, `consumer` and the configured DCP base paths are rejected so they cannot shadow security, DSP or DCP routes.
- Immutable: the tenant update request preserves the ID. Renaming a tenant would change its DID, so it is not supported; create a new tenant instead.

## Changing the public DCP host

The DID contains the configured public host, so changing the host (domain, port or gateway) changes every tenant DID. `did:web` has no continuity across hosts: a new host is a new identity. Planned support (#480, after #448) is an opt-in startup migration, `dcp.participant.migrate-did-host-from=<old host>`, that moves matching tenants' `participantId` to the new DID. Stored Verifiable Credentials are not migrated, because they are bound to the old DIDs and signed under the old issuer DIDs: re-issue them to the new DIDs, update trusted-issuer and trusted-holder lists on counterparties, and note that existing agreements keep the identifiers they were created with. Until #480 lands, plan a host change as a new deployment identity.

## How the DCP adapter resolves a participant

The connector-side classes added for #444 are:

- `TenantParticipantContextConfiguration` registers the adapter only when the DCP SPI class is present, `dcp.participant.resolver=path`, and at least one of `dcp.holder.enabled` or `dcp.verifier.enabled` is enabled.
- The DCP common `PathParticipantContextResolver` reads the request path. For configured base paths (by default `dcp` and `issuer`), it resolves the segment immediately before the base path: `/{tenantId}/dcp/...` → `tenantId`.
- `TenantParticipantContextProvider.find(tenantId)` queries `TenantRepository.findById(tenantId)` on every lookup. An unknown ID returns empty; a disabled tenant is returned with `ParticipantState.DISABLED`; an enabled tenant is returned with `ParticipantState.ENABLED`.
- The context's DID uses the configured public DCP host plus the tenant ID. Local service-entry paths are prefixed with `/{tenantId}`. The current context uses the configured DCP signing-key reference, trusted-issuer settings, and issuer metadata; per-tenant keys remain with #427.
- `RequestParticipantContext.require(request)` combines path resolution and `findEnabled`. An unscoped, unknown, or disabled participant raises `ParticipantNotFoundException` (HTTP 404) before DCP token validation. DCP protocol authentication then validates the Self-Issued ID Token against the resolved participant, including its audience/DID binding.
- `TenantParticipantContextFilter` sets `TenantContextHolder` only for a resolved, enabled DCP path and clears it in `finally`. It supplies connector-side attribution; it does not authenticate the DCP caller or put a tenant ID in a DCP message.
- `TenantParticipantAdminAuthorization` allows an authenticated `ROLE_ADMIN` only when the principal's `User.tenantId` or JWT `tenant_id` equals the selected participant ID. Any principal with `ROLE_SUPER_ADMIN` is denied, including one that also has `ROLE_ADMIN`.

The library remains tenant-agnostic: `dcp-common` defines participant-context interfaces and single-participant defaults, not the connector's `Tenant` type. Another host can provide its own `ParticipantContextProvider`, `ParticipantContextResolver`, and `ParticipantAdminAuthorization`; it does not need to use tenant IDs.

`fixed` remains the connector default. In fixed mode the DCP library's single-participant defaults continue to use `dcp.participant.id` (default `default`) and the existing DCP configuration. Setting `dcp.participant.resolver=path` opts into connector tenant mapping. `dcp.holder.enabled` and `dcp.verifier.enabled` control those DCP modules; `application.auth.dcp.enabled` is a separate switch for DCP authentication on the connector's **DSP protocol** security chain. The connector still has DCP Maven dependencies in this PR; removing them and publishing DCP from a separate project is tracked in #473 (#474/#475).

## Endpoint surfaces

### Connector management APIs (`/api/**`)

Ordinary connector management endpoints such as `/api/v1/tenants`, `/api/v1/catalogs`, `/api/v1/negotiations`, and `/api/v1/transfers` do not use `TenantParticipantContextProvider`. In `INTERNAL` and `KEYCLOAK` modes, `ApiTenantContextFilter` sets `TenantContextHolder` from the authenticated connector `User.tenantId` or JWT `tenant_id`. A super-admin may select a tenant with `X-Tenant-Id`; the connector validates that tenant and audits the delegation. These APIs continue to use the connector's existing admin authorization and tenant-scoped service/repository logic.

### DCP management APIs (`/api/v1/dcp`, `/api/did`, `/api/key`, `/api/dev/token`)

These are DCP library APIs, not ordinary connector management APIs. For example, `DCPAPIController`, `DidDocumentAPIController`, `KeyRotationAPIController`, and the optional token-generator controller call `RequestParticipantContext.requireForAdmin(request, principal)`. The new authorization hook is applied only after `RequestParticipantContext` has selected a participant.

**Current path-mode limitation:** these controller mappings are unprefixed `/api/...` paths. `PathParticipantContextResolver` only resolves a tenant segment before a configured DCP base path, and `TenantParticipantContextFilter` skips requests it cannot resolve. Although `ApiTenantContextFilter` sets `TenantContextHolder` for ordinary `/api/**` authentication, `RequestParticipantContext` does not read that holder. Therefore, in path mode these unprefixed DCP admin calls currently have no participant selected and fail participant resolution (404) before `TenantParticipantAdminAuthorization` runs. The authorization hook alone does not choose a tenant.

To support these management calls per tenant, the connector needs an explicit target-selection bridge: for example, resolve the already-authenticated API tenant context (including the existing `X-Tenant-Id` super-admin delegation) to a participant, or define tenant-addressed DCP admin routes. That bridge is not part of #444 and should be agreed before treating DCP admin APIs as multi-tenant in path mode.

### DSP protocol endpoints (`/{tenantId}/catalog`, `/{tenantId}/negotiations`, `/{tenantId}/transfers`)

These are DSP routes, not DCP routes. Their tenant resolution is independent of the DCP participant adapter:

1. The controller binds `{tenantId}` from the request path.
2. Controllers such as `CatalogController`, `ContractNegotiationProviderController`, and `ProviderDataTransferController` call `TenantAwareProtocolController.resolveTenant(tenantId)`.
3. That helper calls `TenantService.findEnabledTenantById(tenantId)` and sets `TenantContextHolder` to the tenant ID.
4. DSP services use that context for their existing tenant-scoped work. Negotiation properties may separately read `Tenant.participantId`.

Thus `/{tenantId}/catalog`, `/{tenantId}/negotiations`, and `/{tenantId}/transfers` continue to resolve tenants through `TenantService`; #444 does not replace that logic with `ParticipantContextProvider`. It only adds reserved tenant IDs to `TenantService` validation so IDs cannot shadow connector security/DSP routes or configured DCP base paths.

### DCP protocol endpoints and DSP authentication

The DCP Holder controller currently has the unprefixed mapping `/${dcp.base-path.dcp:dcp}`. The path resolver is ready for tenant-addressed requests such as `/engineering-a/dcp/presentations/query`, but #444 does not remap controller URLs; DID-document path serving and tenant-scoped Holder routes are #424 and #425.

Likewise, the DCP authentication switch on DSP routes (`application.auth.dcp.enabled`) is separate from DCP Holder/Verifier auto-configuration. PR #476 does not wire `TenantParticipantContextProvider` into the connector's DSP security chain. The DCP verifier authentication work in #410 must pass the participant selected for a DSP route (for example `/{tenantId}/catalog/...`) to token validation; the current DCP path resolver recognizes DCP base paths, not DSP prefixes. The catalog TCK-specific DCP-authenticated route also needs that route-aware selection.

## Request-flow examples

### DCP protocol request (current path-mode behavior)

```text
POST /dcp/presentations/query
  -> TenantParticipantContextFilter sees no tenant segment before "/dcp" and skips this request
  -> DcpController matches the unprefixed route
  -> RequestParticipantContext.require(request) independently tries to resolve a participant
  -> PathParticipantContextResolver returns empty for this unscoped path
  -> ParticipantNotFoundException (404); token validation is not reached
```

The tenant-addressed route `POST /{tenantId}/dcp/presentations/query` is not mapped by the current `DcpController`. The filter only sets `TenantContextHolder` before downstream handling for paths it resolves, and clears it after downstream handling returns; it does not pass a `ParticipantContext` to the controller. Tenant-scoped Holder routes and presentation queries are tracked by #425 (M2 under #397).

### DSP catalog request

```text
POST /engineering-a/catalog/request
  -> CatalogController binds {tenantId} = "engineering-a"
  -> TenantAwareProtocolController.resolveTenant("engineering-a")
  -> TenantService validates the tenant is enabled and sets TenantContextHolder
  -> CatalogService handles the DSP request using existing tenant-scoped behavior
```

### DCP admin request (path mode)

```text
POST /api/v1/dcp/credentials/request
  -> ApiTenantContextFilter authenticates/binds the connector admin tenant
  -> RequestParticipantContext asks the configured path resolver for a participant
  -> the unprefixed /api path has no DCP tenant segment, so resolution is empty (404)
  -> TenantParticipantAdminAuthorization is not reached
```

This last flow is included to make the current boundary visible for review; it is not presented as supported multi-tenant DCP administration.
