# D-ARC-009 — Standalone DCP Issuer uses one participant identity

## Metadata
- Status: Accepted
- Date: 2026-12-08
- Owner: DCP maintainers
- Reviewers: —
- Confidence: High
- Supersedes: —
- Superseded by: —
- Tags: dcp, issuer, participant-context, runtime-topology
- Risk Level: Medium
- Note: Retroactively documented; the existing Issuer implementation already uses one configured identity.

## Context
The standalone `dcp-issuer` application issues credentials under one Issuer identity. Its
configuration supplies one `dcp.participant.id`, DID, key set and metadata configuration, and the
Issuer protocol and administration routes are fixed at `/issuer/**` and `/api/issuer/**`.
`IssuerIdentity` resolves that configured participant once and shares it across requests from all
Holders. A Holder DID identifies a requesting client; it is not another Issuer participant context.

Persisted Issuer requests and status lists retain `participantContextId` for repository partitioning
and data integrity, as established by #442. In the standalone application, the value is the one
configured Issuer context. Request-status access remains separately bound to the Holder that created
the request (#409).

Issue #426 proposed participant-prefixed Issuer routes, per-participant request and status-list
handling, and participant-specific administration. The standalone Issuer is not deployed as a
multi-participant service, so that behavior would add routing and authorization complexity without
isolating distinct Issuer identities in the supported topology. The DCP specification does not
require one Issuer service deployment to host multiple Issuer participants.

The broader participant-context design in [D-ARC-007](D-ARC-007-dcp-participant-context.md) remains
in effect for participant-aware DCP components and connector tenant identities. This decision narrows
only the standalone Issuer application's runtime scope.

## Decision
Each standalone `dcp-issuer` deployment serves one Issuer participant, selected by its configured
`dcp.participant.id`. Issuer requests, status lists, signing and administration use that fixed
identity; the standalone application does not resolve an Issuer participant from each request or
serve multiple Issuer identities on participant-prefixed routes.

Deployments that need multiple independent Issuer identities must run separate standalone Issuer
deployments, each configured with its own identity and service endpoint.

## Alternatives Considered
- **Route multiple Issuer participants through one standalone application** → rejected because the
  supported deployment has one Issuer identity; the extra routing, per-participant administration
  and status-list separation have no value for that topology.
- **Select an Issuer partition from the requesting Holder's DID or request fields** → rejected
  because those identify the counterparty or request, not the Issuer. Doing so would conflate
  Holder identity with Issuer ownership and make Issuer state depend on untrusted request data.

## Rationale
The existing application configuration sets `dcp.participant.id=Engineering-Issuer` and advertises a
single Issuer service. `IssuerIdentity` documents and implements one DID and key set shared by every
Holder, resolving the configured participant once. `IssuerService` writes requests under that
identity's context, and status-list allocation and revocation use the same fixed Issuer context.
The public status-list endpoint uses globally unique list IDs and does not need a Holder-derived
context.

Keeping this boundary explicit preserves the standalone Issuer's simple deployment and admin model
without weakening Holder ownership checks or connector tenant isolation. The participant-context SPI
and per-participant key support remain useful to Holder, Verifier and connector deployments that
actually host multiple participant identities.

## Consequences

### Positive
- The standalone Issuer has one unambiguous DID, signing identity, metadata set and admin scope.
- Issuer request and status-list records remain partitioned by the configured Issuer context rather
  than by Holder identity.
- The standalone Issuer does not need participant-prefixed routing or cross-participant admin
  authorization.
- Multi-participant Holder, Verifier and connector behavior remains governed by D-ARC-007.

### Negative
- One standalone Issuer process cannot serve multiple independent Issuer identities, metadata sets
  or administrative domains.
- Multiple Issuer identities require separate deployments and their corresponding configuration
  and operations.

### Risks
- **The single-participant boundary may be mistaken for a protocol limitation.** Mitigation: this
  decision is explicitly about the standalone application's deployment topology; a future shared
  multi-Issuer deployment requires a new architecture review and participant-isolation tests.
- **A Holder context may be used accidentally as an Issuer partition.** Mitigation: continue
  resolving the Issuer context through `IssuerIdentity`, keep `participantContextId` internal, and
  retain tests for Holder-bound request status and context-scoped repository queries.

## Related
- Decisions: [D-ARC-007](D-ARC-007-dcp-participant-context.md), [D-ARC-008](D-ARC-008-endpoint-zone-security.md), [D-TEC-013](../technical/D-TEC-013-issuer-admin-api-http-basic.md)
- Docs: [DCP Issuer architecture](../../../dcp/dcp-issuer/ARCHITECTURE.md), [DCP specification gap inventory](../../../dcp/doc/DCP_SPEC_GAPS.md)
- Tickets: #397, #409, #426, #427, #442, #439
