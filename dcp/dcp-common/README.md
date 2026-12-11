# DCP Common Library

This module provides shared models and utilities for DCP (Decentralized Claims Protocol) modules, specifically for the Issuer and Holder/Verifier components.

## Overview

The `dcp-common` library contains:
- **Shared data models**: Common data structures used across DCP modules
- **Utility classes**: Helper functions for DID conversion and other common operations
- **Base classes**: Abstract base classes for DCP messages

## Components

### Models

#### Core Models
- **BaseDcpMessage**: Abstract base class for all DCP protocol messages
- **DidDocument**: W3C DID Document representation with services and verification methods
- **ServiceEntry**: Service endpoint entry in a DID Document
- **VerificationMethod**: Cryptographic verification method for DID Documents

#### Enumerations
- **CredentialStatus**: Status enumeration for credential requests (PENDING, RECEIVED, ISSUED, REJECTED)
- **ProfileId**: Supported DCP profile identifiers (VC11_SL2021_JWT, VC11_SL2021_JSONLD)

### Utilities

- **DidUrlConverter**: Converts URLs and `did:web` identifiers, including complete DID document URLs
- **DidPathResolver**: Maps DID path segments to canonical and compatibility endpoint paths

### Participant context

A DCP host serves one or more participants. `it.eng.dcp.common.participant` defines the SPI the library uses to find out who it acts as; the services take the participant as an explicit parameter and never rely on a thread-local.

| Type | Role | Default (registered only when the host defines no bean) |
|---|---|---|
| `ParticipantContext` | Immutable record: ID, DID, signing key reference, advertised service entries, trusted issuers, issuer metadata configuration and state (`ENABLED`/`DISABLED`). | - |
| `ParticipantContextProvider` | `find(id)` returns the context (also a disabled one, which reports `DISABLED`) or empty for an unknown ID; `findEnabled(id)` never returns a disabled participant. | `SingleParticipantContextProvider`: one participant, ID `dcp.participant.id` (default `default`), built from the `dcp.*` properties. |
| `ParticipantContextResolver` | Determines the participant context ID of an HTTP request. | `FixedParticipantContextResolver` (`dcp.participant.resolver=fixed`). `PathParticipantContextResolver` (`path`) resolves the first path segment before a DCP base path or `/<participantContextId>/did.json`; an unscoped request and a reserved ID resolve to empty. |
| `ParticipantKeyProvider` | `activeSigningKey`, `publishedKeys` (active key plus keys retired within `dcp.key-grace-period`) and `rotate`. Signing, DID document generation and key rotation always go through it. | `DefaultParticipantKeyProvider` for fixed single-participant mode; `ContextParticipantKeyProvider` for path-resolved participant contexts. A host may override either default with its own bean. |
| `ParticipantAdminAuthorization` | Asks the host whether an administration principal may act on a participant. | Allows any administration principal on the single participant. |

`ParticipantContextConfiguration` registers the defaults with `@ConditionalOnMissingBean`; `DcpHolderAutoConfiguration`, `DcpVerifierAutoConfiguration` and `IssuerApplication` import it. The standalone Issuer resolves its one configured identity through `IssuerIdentity` and passes that participant to the key provider; it does not route Issuer requests to different participant identities. A host replaces a default by defining its own bean of that type, ahead of the library configuration. DCP keys are separate from TLS keys.

Controllers use `RequestParticipantContext` at the edge: `require(request)` resolves the usable participant for protocol routes and throws `ParticipantNotFoundException` (`404`, before any token validation) for an unscoped, unknown or disabled participant; `requireForAdmin(request, principal)` additionally asks `ParticipantAdminAuthorization` and throws `ParticipantForbiddenException` (`403`). Asynchronous work receives the `ParticipantContext` as a parameter.

The path resolver never resolves the IDs in `dcp.participant.reserved-ids` (`internal`, `api`, `actuator`, `.well-known` and the DSP protocol prefixes) or the configured base paths. See [DID document resolution and serving](../doc/did-document-resolution.md) for path mapping and endpoint registration details.

In connector path mode, `TenantParticipantContextProvider` assigns each tenant a distinct alias in the configured DCP keystore. The common `ContextParticipantKeyProvider` uses that context's `SigningKeyReference`, creates the key on first use, and scopes active and retired key metadata by participant context ID. Other hosts using path resolution can supply their own context provider and use the same common key lifecycle implementation. Fixed mode continues to use `DefaultParticipantKeyProvider`, including its legacy metadata migration for a configured participant ID. Both providers retain retired public keys in the DID document for `dcp.key-grace-period`; key generation uses self-signed certificates only as PKCS#12 containers, never the TLS CA.

See the [participant signing-key operations guide](../doc/participant-key-management.md) for tenant alias mapping, keystore layout, offline provisioning, rotation, and backup.

In fixed mode, `/.well-known/did.json` remains a compatibility alias for a DID with a path when `dcp.enable-legacy-endpoints=true`. Path mode always returns 404 for the unscoped root; see [D-TEC-017](../doc/decisions/D-TEC-017-fixed-mode-root-did-compatibility.md).

### Self-Issued ID Token validation

`SelfIssuedIdTokenService.validateToken(token, participant)` applies the checks of DCP v1.0.1 §4.3.3 *Validating Self-Issued ID Tokens*. A token is accepted only if all of them pass:

1. `iss` and `sub` are present and equal.
2. `aud` equals this participant's DID.
3. The `sub` DID document resolves, and its `id` equals `sub`.
4. A key is selected from that document:
   - with a `kid` header, the verification method whose ID (absolute DID URL or fragment) or JWK `kid` matches it;
   - without a `kid`, the document's single verification method. A document with several verification methods is rejected.
5. The selected key is referenced by the document's `capabilityInvocation` relationship.
6. The signature verifies with that key. Only EC keys are supported; other key types are rejected.
7. `nbf`, `exp` and `iat` are within limits (120 s clock skew; `iat` at most one hour old).
8. `jti` is present and has not been seen before.

A failed check throws `SecurityException` and publishes a `TOKEN_VALIDATION_FAILED` audit event. Logs carry `iss`, `kid` and the reason, never the token.

`HttpDidResolverService.resolvePublicKey()` returns `null` whenever no key satisfies the selection and relationship rules, so callers reject the token.

The DID documents this library serves (`DidDocumentService`) list their key under `authentication` and `capabilityInvocation`. A document that advertises an `IssuerService` endpoint also lists it under `assertionMethod`, the relationship for Verifiable Credential proofs. When reading other participants' documents:

- Relationship entries may be references, either absolute or `#fragment`. Verification method IDs may also be relative to the document `id`; all IDs are compared as absolute DID URLs.
- An embedded verification method in a relationship is recognized by its `id` only. Its key is used only if the same method is also listed under `verificationMethod`. Otherwise the token is rejected.
- When a `kid` matches no key of a cached DID document, the document is fetched again once (at most every 30 s per document), so a participant that has just rotated its key is accepted.

### Security contract

The library owns DCP protocol authentication only; the host decides how its administration endpoints are protected. It publishes its endpoints as data and ships a fail-closed default for hosts without security. Spring Security is an **optional** dependency: a standalone host adds `spring-boot-starter-security` to get the defaults, and a host without it has no HTTP security from this library at all. The design is in [D-ARC-008](../../doc/decisions/architecture/D-ARC-008-endpoint-zone-security.md).

**Endpoint groups.** `DcpEndpointGroups.from(DcpProperties)` (or `of(dcpBasePath, issuerBasePath)`) returns the groups for the configured `dcp.base-path.*`. The groups hold path patterns and no Spring Security types:

| Group | Paths (default base paths) | Authentication |
|---|---|---|
| Protocol | `/dcp/**`, `/issuer/**` and their participant-prefixed forms `/*/dcp/**`, `/*/issuer/**` | Self-Issued ID Token (DCP v1.0.1 §4.3.3), validated by `DcpAuthenticationFilter` or by the endpoint itself |
| Administration | `/api/issuer/**` → `DCP_ISSUER_ADMIN`; `/api/did/**`, `/api/key/**`, `/api/v1/dcp/**`, `/api/dev/token/**` → `DCP_HOLDER_ADMIN` | Host-defined |
| Public | `/.well-known/did.json`, `/issuer/status/**`, `/*/issuer/status/**`; a DID document at any `/<path>/did.json` (`DcpEndpointGroups.isDidDocumentPath`) | None |

A public endpoint can sit below a protocol or administration pattern (the status lists below `/issuer/**`, a DID document below `/api/issuer`), so a host must evaluate the public group first.

**Authorities.** `DcpAuthorities.DCP_ISSUER_ADMIN` protects the Issuer administration API (approve, reject, key rotation); `DcpAuthorities.DCP_HOLDER_ADMIN` protects the Holder administration endpoints. A host with its own security maps them to its roles (the connector will map them to `ADMIN` and `SUPER_ADMIN`, #446).

**Default chains.** `DcpDefaultSecurityConfiguration` is an auto-configuration that registers its beans only when the host defines no `SecurityFilterChain` (the connector defines its own, so it gets none). Four stateless chains, in this order:

1. Public: the public group, `/actuator/health/**` and `/error` need no credentials.
2. Administration: HTTP Basic with the users of `dcp.admin.users[n]` (`username`, `password` as a `DelegatingPasswordEncoder` hash, `authorities`). `401` without or with wrong credentials, `403` for a user without the authority of the endpoint. With no user configured every administration request gets `401` (fail closed).
3. Protocol: lets requests through to the endpoints, which validate the Self-Issued ID Token themselves (the Issuer and the Credential Service). With `dcp.security.protocol-authentication.enabled=true` the chain runs the `DcpAuthenticationFilter` instead, through the host's `DcpCallerVerifier` bean, and answers `401` for a missing or invalid token.
4. Every other path is denied.

Passwords and their hashes are never logged. See [`CONFIGURATION_PROPERTIES.md`](../CONFIGURATION_PROPERTIES.md#16-administration-users-and-default-security-chains) for the properties.

A host that component-scans `it.eng.dcp.common` must exclude auto-configuration classes from that scan (`@ComponentScan(excludeFilters = @Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class))`), as the Issuer and the Holder and Verifier auto-configurations do, so the "no chain defined by the host" condition is evaluated after the host's own beans.

#### Using the library outside the TRUE Connector

1. **Add the dependencies.** `dcp-common` plus the role modules you need (`dcp-holder`, `dcp-verifier`), and `spring-boot-starter-security` yourself, because it is optional in `dcp-common`. Without Spring Security on the classpath the library registers no HTTP security.
2. **Standalone application with no security of its own.** Define no `SecurityFilterChain` and the default chains apply. Configure the administration users (the only required step; without them every administration request gets `401`):

   ```properties
   dcp.admin.users[0].username=dcp-admin
   dcp.admin.users[0].password={bcrypt}$2a$10$<bcrypt hash of the password>
   dcp.admin.users[0].authorities[0]=DCP_ISSUER_ADMIN
   dcp.admin.users[0].authorities[1]=DCP_HOLDER_ADMIN
   ```

   Give each user only the authorities it needs, and keep the hash in a secret store. Adjust `dcp.base-path.dcp` and `dcp.base-path.issuer` if the DCP routes collide with yours; the chains follow them. To have the chain authenticate protocol requests as well, expose a `DcpCallerVerifier` bean (the Verifier module provides `VerifierServiceCallerVerifier`) and set `dcp.security.protocol-authentication.enabled=true`.
3. **Application with its own security.** As soon as the application defines any `SecurityFilterChain`, the library registers none and ignores `dcp.admin.*`; you protect the endpoints yourself, using the groups and authorities as the contract:

   ```java
   DcpEndpointGroups groups = DcpEndpointGroups.from(dcpProperties);

   // 1. public first: a public path can sit below a protocol or administration pattern
   // 2. administration: map DcpAuthorities.DCP_ISSUER_ADMIN / DCP_HOLDER_ADMIN to your roles
   // 3. protocol: add DcpAuthenticationFilter (with DcpAuthenticationProvider) to authenticate Self-Issued ID Tokens
   // 4. deny everything else
   groups.administrationEndpoints().forEach(endpoint ->
           authorize.requestMatchers(endpoint.pathPattern()).hasAuthority(endpoint.authority()));
   ```

   Keep the administration and protocol chains separate: an administration credential must not authenticate a protocol call, and the reverse. The connector's `ConnectorSecurityConfig` is a worked example.
4. **Scan exclusion.** If you component-scan `it.eng.dcp.common` yourself, apply the `AutoConfigurationExcludeFilter` exclusion described above.

### Participant-scoped persistence

`KeyMetadata` and `DcpAuditEvent` (both in this module) each carry a required `participantContextId`. `KeyMetadataRepository`/`KeyMetadataService` scope every finder by it and `KeyMetadata.Builder.build()` rejects a missing value, like the other participant-scoped DCP models. `DcpAuditEvent.Builder.build()` instead defaults it to `ParticipantContext.DEFAULT_ID` when not set explicitly, because its many call sites across every DCP module still go through `DcpAuditEventPublisher`'s convenience method without a real participant ID — full per-event attribution is deferred to #428. `KeyService` receives the participant context ID for key loading, first-use metadata initialization and rotation; each tenant uses its distinct keystore alias, while the standalone Issuer uses the one ID configured by `dcp.participant.id`. For a fixed participant with a non-default ID, `DefaultParticipantKeyProvider` re-keys legacy active and recently retired metadata from `default` before using the keys. `it.eng.dcp.common.migration.ParticipantContextMigration` runs once at startup (`ApplicationReadyEvent`), backfilling `default` on any pre-existing document across all participant-scoped DCP collections (holder, issuer and common) that is missing the field, and (re)creating the compound indexes that lead with `participantContextId`. The migration is idempotent: re-running it is a no-op once every document already carries the field.

## Dependencies

- **Jackson**: For JSON serialization/deserialization
- **Lombok**: For reducing boilerplate code
- **Nimbus JOSE+JWT**: For JWT handling
- **Jakarta Validation**: For bean validation
- **Spring Data MongoDB**: For MongoDB annotations (provided scope)

## Usage

This module is intended to be used as a dependency in other DCP modules:

```xml
<dependency>
    <groupId>it.eng</groupId>
    <artifactId>dcp-common</artifactId>
    <version>${revision}</version>
</dependency>
```

## Package Structure

```
it.eng.dcp.common
├── participant/    # Participant context SPI and single-participant defaults
├── model/          # Shared data models
│   ├── BaseDcpMessage.java
│   ├── CredentialStatus.java
│   ├── DidDocument.java
│   ├── ProfileId.java
│   ├── ServiceEntry.java
│   └── VerificationMethod.java
└── util/           # Utility classes
    ├── DidPathResolver.java
    └── DidUrlConverter.java
```

## Building

This module is built as part of the parent project:

```bash
mvn clean install
```

Or build only this module:

```bash
cd dcp-common
mvn clean install
```

## Testing

Run tests with:

```bash
mvn test
```

## Version

Current version: 0.6.4-SNAPSHOT (inherited from parent)

