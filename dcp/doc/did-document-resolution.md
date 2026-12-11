# DID Document Resolution and Serving

This note describes how DCP `did:web` identifiers map to DID document URLs and how the DCP modules serve the
document for the participant context selected by a request. The participant-context architecture is recorded in
[D-ARC-007](../../doc/decisions/architecture/D-ARC-007-dcp-participant-context.md). Connector path mode uses
participant-specific signing keys; the standalone Issuer remains fixed to one configured identity under
[D-ARC-009](../../doc/decisions/architecture/D-ARC-009-standalone-dcp-issuer-single-participant.md). The fixed-mode
root compatibility alias is recorded in [D-TEC-017](decisions/D-TEC-017-fixed-mode-root-did-compatibility.md).

## Resolving a `did:web` identifier

The DID host is the authority and each remaining DID component is a URL path segment. A DID without path
components resolves at the well-known location; a DID with path components resolves to `did.json` below the full
path:

| DID | DID document URL |
|---|---|
| `did:web:example.com` | `https://example.com/.well-known/did.json` |
| `did:web:example.com:tenant-a` | `https://example.com/tenant-a/did.json` |
| `did:web:example.com:org:tenant-a` | `https://example.com/org/tenant-a/did.json` |

`HttpDidResolverService` uses the full URL produced from the DID, including every path component, as both the fetch
URL and cache key. It does not reduce a path DID to the host or substitute the root well-known document.
The scheme follows `DcpTransportSecurity`: HTTPS by default; `dcp.allow-insecure-http=true` permits HTTP only for
development when server TLS is disabled.

## Outbound token audience discovery

`tools.CredentialUtils` resolves the audience DID from a remote service URL when creating an outbound
Self-Issued ID Token. In fixed mode it fetches the host's root well-known document; the fixed-mode compatibility
alias above keeps that lookup working when the remote configured DID has a path. In path mode it fetches
`/<participantContextId>/did.json` for a non-reserved first target path segment, or the remote host's root well-known
document when there is no participant path. A failed participant-document lookup does not fall back to the root.
This remote lookup does not change the local rule that a path-mode connector's own root endpoint returns 404. The
resolved DID document's `id` becomes the token audience.

## Selecting and serving a participant document

`DidDocumentService` takes a `ParticipantContext` explicitly. It builds the document ID, published verification
methods, and service entries from that context; connector service entries include the participant's route prefix
and use the public base URL and transport scheme from DCP configuration. The controller resolves the context at
the HTTP boundary and passes it to the service.

- With the `fixed` resolver, the single configured participant is served only at the URL implied by its configured
  DID: `/.well-known/did.json` for a DID without a path, or the complete `/<path>/did.json` route for a DID with a
  path. When `dcp.enable-legacy-endpoints=true`, `/.well-known/did.json` is also retained as a compatibility alias
  for a path DID. A path-scoped `/<path>/.well-known/did.json` compatibility route is registered when automatic path
  registration is enabled; the last-segment alias is controlled by the same legacy setting.
- With the `path` resolver, the connector serves each tenant at `/<participantContextId>/did.json`. The participant context ID
  is resolved to an enabled context for each request. An unknown or disabled participant returns 404. The
  unscoped `/.well-known/did.json` route also returns 404; it never falls back to a tenant. The path route is
  registered when `dcp.auto-register-path-endpoints=true`.

For connector tenants, the path DID has one participant-ID component (`did:web:<host>:<tenantId>`). A
multi-component DID path is supported by the exact configured route in fixed mode; it is not interpreted as
multiple tenant IDs.

## Spring endpoint registration

In fixed mode, `GenericDidDocumentController` registers the exact DID-derived path from the configured DID with
Spring MVC's `RequestMappingHandlerMapping` during bean initialization. The static root mapping serves a host-only
DID canonically and can serve a path DID as a compatibility alias when `dcp.enable-legacy-endpoints=true`.
Automatic path registration also keeps the former path-scoped well-known URL as a compatibility route; the legacy
setting controls the root and last-segment aliases.

In path mode, the application registers one participant-path handler, not one Spring mapping per tenant. The
handler resolves the participant context from the request on every call, so adding, disabling, or removing a
tenant does not require restarting the application or refreshing a mapping registry. `PathParticipantContextResolver`
recognizes `/<participantContextId>/did.json` as well as `/<participantContextId>/<dcpBase>/...` and
`/<participantContextId>/<issuerBase>/...`. The endpoint is public discovery: it is outside the connector's authenticated
DCP protocol matcher and currently reaches its permit-all default chain. Hosts that deny unmatched paths must
explicitly allow the DID-document paths in their public-discovery zone (see D-ARC-008).

The connector supplies the path-based resolver and tenant-backed participant provider through its Spring
configuration. The DCP common module remains independent of connector tenant types; it depends only on the
participant-context SPI.

## Participant signing keys

In connector path mode, `TenantParticipantKeyProvider` uses a distinct alias for each tenant in the configured DCP
keystore. A tenant key is created on first use; signing, key rotation, key metadata and DID-document publication use
the routed participant context. A retired public key remains published for `dcp.key-grace-period`.

The default provider serves only the participant configured by `dcp.participant.id`. The standalone Issuer uses
that provider through `IssuerIdentity` for its one configured identity and does not resolve an Issuer participant
from request paths or Holder data. DCP signing key pairs use self-signed certificates only as PKCS#12 containers;
they are separate from TLS keys and are never issued by the TLS CA.
