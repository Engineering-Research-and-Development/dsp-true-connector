# D-TEC-017 — Fixed-mode root DID compatibility for path DIDs

## Metadata
- Status: Accepted
- Date: 2026-12-03
- Owner: DCP
- Reviewers: —
- Confidence: Medium
- Supersedes: —
- Superseded by: —
- Tags: dcp, did, compatibility, security, outbound-authentication
- Risk Level: Medium

## Context

Issue #424 makes a path DID resolve canonically at `/<path>/did.json`. The accepted participant-context design
D-ARC-007 also requires the root `/.well-known/did.json` to return 404 when a DID has a path, including a fixed
single-participant DID.

The connector's existing outbound DCP credential helper, `CredentialUtils`, discovers a peer DID by fetching the
origin's `/.well-known/did.json` from a service URL. A service URL does not necessarily include the peer DID path:
the CI connector DIDs include a role path while their configured service endpoints remain at `/dcp`. Removing the
fixed-mode root document therefore breaks outbound DCP authentication for those existing deployments. In path
mode, the participant context ID is present in the service URL and the helper can instead fetch `/<participantContextId>/did.json`.

## Decision

In `fixed` mode, when the configured DID has a path, serve the configured single participant from
`/.well-known/did.json` as a compatibility alias while `dcp.enable-legacy-endpoints=true`. The canonical
`/<path>/did.json` route remains registered. In `path` mode, the root route always returns 404, regardless of the
legacy setting; the request must name a participant context at `/<participantContextId>/did.json`.

## Alternatives Considered

- **Remove the root alias and change every outbound caller to carry the target DID explicitly** → rejected for this
  ticket because the existing outbound credential helper accepts only a target URL and the change would require a
  wider call-chain/API refactor.
- **Serve a default participant from the root in path mode** → rejected because it would make an unscoped request
  identify one participant in a multi-participant deployment, contrary to D-ARC-007.
- **Serve the root alias for every fixed path DID without a compatibility switch** → rejected because operators
  need a way to disable the non-canonical route.

## Rationale

The fixed-mode alias preserves URL-based outbound DID discovery where the remote service URL does not carry its
DID path, while the path-mode rule still prevents an unscoped request from falling back to a tenant. The existing
`dcp.enable-legacy-endpoints` property provides the compatibility boundary without adding another configuration
switch.

## Consequences

### Positive
- Existing fixed-mode DCP outbound authentication continues to resolve path DIDs through the current URL-based
  discovery helper.
- The canonical DID-derived endpoint remains available for conforming resolvers.
- Multi-participant path mode never serves an unscoped DID document.

### Negative
- A fixed path DID can be retrieved from a URL that is not its canonical `did:web` resolution URL.
- The root compatibility endpoint is enabled by default until operators disable legacy endpoints.

### Risks
- **Clients may treat the compatibility alias as canonical.** Document it as a legacy alias and keep the DID `id`
  equal to the path DID.
- **The root alias could leak one participant in path mode.** Keep the path-mode check before participant lookup
  and test that root requests return 404 regardless of the legacy setting.

## Related
- Decisions: [D-ARC-007](../../../doc/decisions/architecture/D-ARC-007-dcp-participant-context.md),
  [D-TEC-016](deprecated/D-TEC-016-temporary-did-document-key-publication.md)
- Docs: [DID document resolution and serving](../did-document-resolution.md)
- Implementation: [`CredentialUtils`](../../../tools/src/main/java/it/eng/tools/util/CredentialUtils.java)
- Tickets: #424, #427
