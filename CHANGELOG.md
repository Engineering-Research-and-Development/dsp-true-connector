# Changelog

All notable changes to this project will be documented in this file.

## [Unreleased]

### Added
- Per-participant DCP signing keys and rotation (#427): `dcp-common` provides a path-mode key provider that uses each participant context's signing-key reference and participant-scoped metadata; connector tenants receive distinct deterministic aliases, with retired public keys retained for the configured grace period. The standalone Issuer continues to use the fixed provider and re-key legacy default-context metadata on upgrade. Shared keystore updates use a cross-process file lock, classpath keystores use a writable filesystem overlay, and CI Compose uses dedicated DCP-only volumes instead of TLS `/cert` mounts. Added an operator guide and DCP-only key-provisioning scripts.
- Tenant-scoped DCP Holder routes and records (#425): path mode serves Holder protocol operations under `/<tenantId>/dcp/**`, binds token validation to the routed participant, and keeps presentation queries, credential delivery, and status updates scoped to that participant. Holder admin APIs use the caller's authenticated tenant; only a tenant-bound `ROLE_ADMIN` may act, and `ROLE_SUPER_ADMIN` is denied. Fixed-mode routes are unchanged.
- Tenant `participantId` aligned with the tenant DID in path mode (#479): with `dcp.participant.resolver=path`, `participantId` is optional on tenant creation and defaults to `did:web:<host>:<tenantId>`; a different value is rejected with HTTP 400, and one startup WARN is logged per enabled tenant whose `participantId` mismatches. `fixed` mode is unchanged.
- Connector endpoint security zones (#446): the connector composes DCP endpoint groups into explicit public and DCP protocol chains, maps DCP administration authorities to connector admin roles, separates INTERNAL UI and protocol JWTs, rejects wrong-zone credentials with 401, and denies unmatched paths. DCP Holder and Issuer endpoints retain their role-specific token validation; the verifier-backed DCP filter is used only on the DSP zone when `application.auth.dcp.enabled=true`. Platform tokens are not accepted on admin routes.
- DCP library security contract and standalone default chains (#445): `dcp-common` publishes the endpoint groups (`DcpEndpointGroups`: protocol, administration with the authority each needs, public) and the admin authorities (`DcpAuthorities`: `DCP_ISSUER_ADMIN`, `DCP_HOLDER_ADMIN`), and auto-registers default security chains (public, administration with HTTP Basic from `dcp.admin.users[n]` and fail closed without a user, protocol, deny) only when the host defines no `SecurityFilterChain`; the connector gets none. `dcp.security.protocol-authentication.enabled=true` runs the DCP authentication filter on the protocol endpoints. See [`dcp/dcp-common/README.md`](dcp/dcp-common/README.md#security-contract).
- DCP DID document path support (#424): `did:web` path segments now resolve to `/<path>/did.json`; fixed-mode endpoints follow the configured DID and retain a root compatibility alias, while path mode registers one request-resolved `/<participantId>/did.json` route and returns 404 for unscoped, unknown or disabled participants. `CredentialUtils` resolves path-mode audience DIDs from the participant prefix in the target service URL. Temporary path-mode DID documents publish the configured public key only; see [D-TEC-016](dcp/doc/decisions/D-TEC-016-temporary-did-document-key-publication.md), [D-TEC-017](dcp/doc/decisions/D-TEC-017-fixed-mode-root-did-compatibility.md) and follow-up #427 for per-participant keys.
- Connector DCP tenant participant adapter (#444): with `dcp.participant.resolver=path`, enabled tenants resolve to tenant-scoped participant contexts with tenant DIDs and service URLs; tenant lookups are fresh, connector request context is set and cleared per DCP request, tenant admins are bound to their own participant, and reserved tenant IDs include the DCP base paths and connector/DSP zones. The default remains `fixed`; DCP project/package separation is tracked in #473 (slices #474 and #475).
- DCP participant context contract test kit (#443): new module `dcp/dcp-spi-testkit` publishes the abstract JUnit 5 contracts `ParticipantContextProviderContractTest`, `ParticipantContextResolverContractTest` and `ParticipantKeyProviderContractTest` (unknown and disabled participants, one DID per context, unique DIDs, no arbitrary resolution of unscoped requests, reserved IDs never resolved, active key signs, previous key published for the grace period and then removed, no key shared between participants). A host adds the module with `<scope>test</scope>` and subclasses the contracts; multi-participant cases are skipped for single-participant implementations. The kit's own tests run the contracts against the DCP common fixed and path-mode defaults, with a shared keystore for path-mode participants. See `dcp/dcp-spi-testkit/README.md`.
- DCP participant context SPI (#441): `dcp-common` gains `ParticipantContext`, `ParticipantContextProvider`, `ParticipantContextResolver` (`fixed` and `path`), `ParticipantKeyProvider` and `ParticipantAdminAuthorization`, each with a single-participant default (participant ID `default`, built from the `dcp.*` properties) that a host replaces by defining its own bean. New properties `dcp.participant.resolver`, `dcp.participant.id`, `dcp.participant.reserved-ids`, `dcp.base-path.dcp`, `dcp.base-path.issuer` and `dcp.key-grace-period`. A DID document now also publishes the keys retired within the grace period.
- DCP records partitioned by participant context (#442): `VerifiableCredential`, `CredentialStatusRecord`, `ConsentRecord`, `CredentialRequest`, `KeyMetadata` and `StatusList` all carry a required `participantContextId` (the builder rejects a missing value), and every repository finder is scoped by it (no unscoped `findAll`/cross-participant query remains). A new idempotent `ParticipantContextMigration` backfills `default` on legacy documents and creates participant-leading indexes on startup for all affected collections. `DcpAuditEvent` also carries the field, but its many call sites across `dcp-common`/`dcp-holder`/`dcp-issuer`/`dcp-verifier` still go through the existing `DcpAuditEventPublisher` convenience method, which does not yet pass a real participant ID; `DcpAuditEvent.Builder.build()` therefore defaults it to `default` for now, with full per-event attribution deferred to #428. `StatusListController`'s public, unauthenticated status-list-serving endpoint remains intentionally unscoped (list IDs are globally-unique), while allocation and revocation are scoped to the issuer's own participant context; `CachedStatusList` (holder-side cache of another issuer's public status list) stays unscoped for the same reason.
- `DcpScope` (`dcp-common`): parses DCP scopes (`[alias]:[discriminator]`, optional action suffix) and qualifies credential types as `org.eclipse.dspace.dcp.vc.type:<Type>`.
- DCP holder: a presentation query carrying `presentationDefinition` (without `scope`) now returns `501 Not Implemented` after authentication and validation, as DCP v1.0.1 §5.4.1.1 allows for Credential Services without Presentation Exchange support. A query with both `scope` and `presentationDefinition`, or neither, still returns `400`.
- DCP Issuer status lists (#417): credentials of `vc11-sl2021/jwt` carry a StatusList2021 entry and credentials of `vc20-bssl/jwt` a BitstringStatusList entry whose `statusListCredential` is a resolvable URL, `<dcp.base-url>/issuer/status/{listId}`. That public endpoint serves the list as a compact JWT signed by the Issuer (`application/jwt` or `application/vc+ld+jwt`). New admin operation `POST /api/issuer/status-lists/{listId}/entries/{index}/revoke` sets the entry's bit, re-signs the list and emits `CREDENTIAL_REVOKED`. `dcp.base-url` is now required: the Issuer fails at startup without it.
- ADR [D-ARC-007](doc/decisions/architecture/D-ARC-007-dcp-participant-context.md) — DCP participant context (#423): DCP identities, routes, keys and data are partitioned per participant context, and the connector maps each tenant to one participant with the DID `did:web:<host>:<tenantId>`. Glossary entries *participant context* and *participant context ID*. Documentation only; no behavior change.
- ADR [D-ARC-008](doc/decisions/architecture/D-ARC-008-endpoint-zone-security.md) — endpoint zone security (#440): one filter chain, token type and verifier per URL zone, new DCP protocol and public zones, deny by default, the token generator and Issuer admin API decisions, the DCP library security contract, per-zone disabled mode (`application.auth.zone.<admin|dsp|dcp|internal>.enabled`, `application.auth.disabled-zones-acknowledged`, `application.auth.disabled.*`) and the inventory of the paths the permit-all default chain serves today. Documentation only; no behavior change.

### Changed
- DCP participant administration now allows only a tenant-bound `ROLE_ADMIN` to administer its own participant; principals with `ROLE_SUPER_ADMIN` are denied for these DCP operations. Ordinary connector user and tenant administration is unchanged.
- DCP services take the participant context explicitly (#441): `SelfIssuedIdTokenService`, `DidDocumentService`, the Holder and Verifier services, the VP signer and the Holder key-rotation endpoint sign and publish keys through `ParticipantKeyProvider`. Holder and Verifier controllers resolve the participant of a request through `RequestParticipantContext`; the Issuer is a single central service whose services and controllers take no participant (its single identity comes from `IssuerIdentity`); an unknown or disabled participant answers `404`. The DCP and issuer controller base paths follow `dcp.base-path.dcp` and `dcp.base-path.issuer` (defaults `dcp` and `issuer`). Single-participant behaviour is unchanged.
- DCP credential writes (#408): preserve the Holder's original access token on the internal Issuer request, forward it inside Issuer-signed Self-Issued ID Tokens for delivery and rejection, and validate both tokens at the Holder before processing. The Holder's credential-request helper now includes an access token.
- **Upgrade note (DCP issuer, #415).** Credential object ids are `urn:uuid:<uuid>`, matching the `format: uri` of the CredentialObject schema. The shipped `credential-metadata-configuration.properties` samples use the new form, and an entry without `id` gets a generated `urn:uuid:` id. Bare-UUID ids in an existing `dcp.credentials.supported[n].id` must be prefixed with `urn:uuid:`; holders read the new ids from issuer metadata and must request those.
- DCP presentation queries sent by the Verifier now carry qualified scopes (`org.eclipse.dspace.dcp.vc.type:<Type>`) instead of bare credential types. The holder still accepts unqualified scopes such as `MembershipCredential` as type scopes and logs a deprecation warning. The shipped `dcp.vp.scope` values (connector profiles, CI, TCK, e2e) use the qualified form.
- DCP endpoints use HTTPS by default (DCP v1.0.1, Transport Security). `DcpTransportSecurity` is the single policy point: the DID resolver, the derived advertised base URL, the issuer metadata URL of sparse credential offers, the discovered `IssuerService` and `CredentialService` endpoints and the holder presentation endpoint must be `https`, and `dcp.base-url` and `issuer-location` entries are validated at startup (`InsecureEndpointException`). The new development property `dcp.allow-insecure-http=true` re-enables `http` and logs a startup warning; the `http` scheme is then derived only when `server.ssl.enabled=false`. Every shipped dev, test, CI and e2e DCP configuration sets it. `InsecureEndpointException` moved from `dcp-holder` to `dcp-common`.
- Issuer: when any requested credential cannot be issued, no credential is delivered and the holder gets `REJECTED` with a reason naming the failed credential IDs (DCP 1.0.1 §6.5.1), instead of the remaining credentials with `ISSUED`. `CredentialIssuanceService.generateCredentials` throws `CredentialIssuanceException`; the approve endpoint answers 500 and the request is stored as `REJECTED`, or stays pending if the rejection could not be delivered.
- **Upgrade note (DCP issuer, #414).** The issuer now validates `credential-metadata-configuration.properties` at startup. Every `dcp.credentials.supported[n]` entry must have `id`, `credentialType`, `credentialSchema` and `offerReason`, and IDs must be unique. Before upgrading, add `credentialSchema` and `offerReason` (both were optional before) and an explicit `id` to every entry, or the issuer fails to start.
- **Upgrade note (DCP issuer, #405). Security:** the standalone Issuer's administration API (`/api/issuer/**`: approve, reject, credential revocation, key rotation) now requires HTTP Basic and the authority `DCP_ISSUER_ADMIN` (401 without valid credentials, 403 without the authority); before, it accepted any caller. Users come from `dcp.admin.users[n].username`, `.password` (`DelegatingPasswordEncoder` hash, for example `{bcrypt}…`) and `.authorities`. None is configured by default, so every administration request gets 401 until one is added (fail closed); invalid entries stop startup. The DCP protocol endpoints, DID documents and `/actuator/health` are unchanged; other paths, such as `/actuator/info`, are now denied. New dependency `spring-boot-starter-security` (managed by the Spring Boot BOM) in `dcp-issuer`. CI (`docker-compose-dcp.yml`, Newman) and the DCP e2e tests send credentials. See [D-TEC-013](doc/decisions/technical/D-TEC-013-issuer-admin-api-http-basic.md) and `dcp/dcp-issuer/DEPLOYMENT.md`.
- DCP Issuer security (#445): `IssuerSecurityConfig` is removed; the standalone Issuer gets the same chains and the same `dcp.admin.users[n]` properties from the DCP library default (`DcpDefaultSecurityConfiguration`). Behaviour is unchanged except that the public `/.well-known/**` is narrowed to `/.well-known/did.json`, as listed in D-ARC-008; the Basic realm is now `dcp-admin`. The DCP e2e Holder+Verifier application also gets the default chains, so its administration endpoints (`/api/dev/token/**`, `/api/v1/dcp/**`, `/api/did/**`, `/api/key/**`) need a user with `DCP_HOLDER_ADMIN`. A host that component-scans `it.eng.dcp.common` must exclude auto-configuration classes from the scan.

### Fixed
- DCP authentication on the DSP protocol chain (#410): with `application.auth.dcp.enabled=true` the `/{tenantId}/connector`, `/catalog`, `/negotiations`, `/transfers` and `/consumer` paths are authenticated by a verifier-backed Self-Issued ID Token filter instead of the pass-through stub that answered every request with 401. DCP replaces the configured mode on this chain: a valid token whose `aud` is the routed participant's DID gets `ROLE_CONNECTOR`; an invalid token, a platform or `INTERNAL` token, a missing bearer or an unroutable participant gets 401, never anonymous access. The reusable component (`DcpAuthenticationFilter`, `DcpAuthenticationProvider`, `DcpCallerVerifier`, principal `DcpCaller`) lives in `dcp-common` (`spring-boot-starter-security` is optional there); `dcp-verifier` implements the verifier SPI. The connector's `DcpAuthenticationFilter` stub, `DcpVerifierAuthenticationFilter`, `DcpVerifierAuthenticationProvider`, `DcpBearerToken` and the unused `WebSecurityConfig` are removed, and `dcp.vp.enabled` no longer gates inbound authentication. Outbound protocol requests sent through `OkHttpRestClient.sendRequestProtocol(..., Supplier)` now carry a Self-Issued ID Token addressed to the target's DID when `dcp.vp.enabled=true` (`CredentialUtils.isDcpOutboundEnabled()`), falling back to the provider credentials otherwise; before, the supplier always yielded the `INTERNAL`/`KEYCLOAK` token, which a DCP-authenticated peer now rejects. In `ci/docker`, `application.auth.dcp.enabled` now follows `CONNECTOR_A_DCP_ENABLED` / `CONNECTOR_B_DCP_ENABLED`, so only `docker-compose-dcp.yml` enables it. See `doc/security.md` and D-ARC-008.
- DCP issuer: `GET /issuer/requests/{requestId}` returns the credential request status only to the client that created it (token subject equals the stored holder DID). Any other authenticated client, and requests without a stored owner, get `404`, the same as for an unknown request, so existence is not revealed (DCP 1.0.1 section 6.8).
- The DCP token generator (`/api/dev/token/generate`, `/api/dev/token/generate/token`) is no longer public: it signs Self-Issued ID Tokens with the connector's DID key. `TokenGeneratorAPIController` is now registered only when the dev-only property `dcp.dev.token-generator.enabled=true` is set (default `false`, so the endpoints answer 404); the `permitAll` rule for `/api/dev/token/**` is removed, so when enabled the path stays in the `/api/**` zone and needs an admin (401 without credentials, 403 for a non-admin). The CI connector properties set the property and the `dcp-obtain-vc` and `dcp-credential-issuance-tests` Newman collections log in as `admin@mail.com` before generating tokens. The DCP e2e holder/verifier application sets the property; it has no admin zone to authenticate against.
- DCP Issuer status lists (#417): allocating a status entry no longer sets its bit, so newly issued credentials are no longer revoked. Allocation is tracked by a counter and indices are never reused. Lists hold 131072 entries with index 0 at the left-most bit, as the status list specifications define.
- DCP Self-Issued ID Tokens are now verified (DCP §4.3.3, #398). Previously the signature check was disabled and the DID resolver returned the first key of the DID document, so any self-signed token for any DID was accepted.
  - The signature must verify with a key from the `sub` DID document that the `capabilityInvocation` relationship references.
  - `sub` must equal the resolved DID Document `id`.
  - Key selection follows the `kid` rules: a matching verification method; without `kid`, the single verification method, and rejection when there are several.
  - Our DID documents now list the key under `authentication` and `capabilityInvocation`, and under `assertionMethod` when they advertise an `IssuerService`.
  - Token validation no longer logs the token claims.
- DCP replay protection no longer has a gap after token expiry (#399). A Self-Issued ID Token is accepted until `exp` plus the clock skew, but its `jti` was remembered only until `exp`, so a captured token could be replayed once more in that window. The `jti` is now kept until `exp` plus the skew. `nbf`, `exp`, `iat` and the replay cache use one setting, the existing `dcp.clock-skew-seconds` property (default 120), which token validation did not read before.
- DCP Verifier now always enforces holder binding (DCP §5.4.3, #401). Previously the check ran only when a credential's `sub` was present and different, and it read only the VC 1.1 `vc.credentialSubject`. VC 2.0 credentials, and credentials without `sub` or `credentialSubject.id`, skipped it, so a participant could present another participant's credential inside its own presentation. Now:
  - every `credentialSubject.id`, under `vc` (VC 1.1) or top-level (VC 2.0), single or array, must equal the presenting holder's DID;
  - a missing subject ID is rejected;
  - a `sub` claim, when present, must also match;
  - for a VC 1.1 JWT with a single subject and no `credentialSubject.id`, `sub` is used as the subject ID (VC-JWT 1.1 encoding);
  - a subject ID that is a DID URL with a fragment does not match the holder.
- DCP Credential Service authorizes presentation queries only through a validated access token (DCP v1.0.1 §5.1 steps 6–7, §5.3.1, §5.4.1.2, #407). Before, the Verifier forwarded the holder's inner token as its bearer token and `PresentationService` trusted the `scope` of any valid token; a token without `scope` returned every stored credential of the requested types, across holders.
  - The Verifier (`VerifierService`) now sends a Self-Issued ID Token of its own (`aud` = holder DID) carrying the received access token in `token`. `DcpVerifierClient.fetchPresentations()` requires that token.
  - The access token is a JWT signed with the holder's DID key: `typ` `at+jwt`, `iss` = `sub` = holder DID, `aud` = Verifier DID, `scope` (ADR D-TEC-014). `createStsCompatibleToken()` used to set its `aud` to the holder DID. `PresentationAccessTokenGenerator` produces the same format; its unused opaque-token and presentation-ID helpers are removed. A token typed `at+jwt` is never accepted as a Self-Issued ID Token.
  - `/dcp/presentations/query` validates the Verifier's token, then the access token: issued by this holder, `aud` = the Verifier's `sub`, signature, validity. A missing access token or an invalid token of either kind gets 401.
  - Effective scopes = requested ∩ authorized; a type scope no longer authorizes an ID scope with the same value. Unauthorized scopes are dropped (2xx with fewer presentations), and an access token without scopes authorizes nothing. Lookups are constrained to the holder DID, in its plain and percent-encoded `did:web` forms (`findByHolderDidInAndCredentialTypeIn`, `findByHolderDidInAndIdIn`); the unscoped `findAll()`, `findByCredentialTypeIn()` and `findByIdIn()` paths are removed.
  - The presentation rate limit is keyed by the Verifier DID.
- DCP Verifier checks presentation and credential proofs against the verification relationships DCP requires (DCP §5.4.3, #402). Before, both proofs accepted any `assertionMethod` or `capabilityInvocation` key, and a VP also an `authentication` key. Now the VP must be signed with an `authentication` key of the holder, and each VC with an `assertionMethod` key whose verification method DID is the VC `iss`; a VC `issuer` property naming another DID is rejected. A tampered VP or VC, a VC signed with another DID's key and a VP key without `authentication` are rejected. The unused Holder-side `PresentationValidationService` (with `ValidationReport` and `ValidationError`) is removed, so `VerifierService` is the only presentation validation path. `HttpDidResolverService.resolveVerificationMethod()` returns the selected verification method's absolute ID with its key.
- DCP Verifier now binds the presenting party to the Self-Issued ID Token subject (DCP §4.3.3, #400). Previously it took the holder DID from the `iss` of the access token in the `token` claim, which it does not verify, so a participant could wrap another participant's access token in its own valid token, query the other participant's Credential Service and be authenticated as that participant. Now the holder DID, the queried Credential Service and the authenticated principal come from the validated `sub`, and an access token whose `iss` names a different DID is rejected (its `sub` is implementation-defined and not compared). An access token without `iss` is no longer rejected for that reason alone.
- DCP Issuer: credentials of types without a dedicated generator, issued without a status list, now carry the holder DID in `sub` and `credentialSubject.id`. `GenericCredentialGenerator` used the holder-side request ID (`holderPid`) instead, so the Verifier's holder binding (#401) rejected them as "Credential subject mismatch". This affected every profile except `vc11-sl2021/jwt` and `vc20-bssl/jwt` (tracker #437).
- DCP message models now follow the published schemas (DCP §6.5.1, §6.6.1, #411).
  - `CredentialMessage`: `credentials`, `holderPid` and `rejectionReason` are optional. A rejection without credentials or reason, such as spec Example 9, is accepted and recorded instead of getting HTTP 400. Absent optional fields are omitted from JSON, so `rejectionReason` is never sent as `null`.
  - The Issuer's rejection messages no longer carry the placeholder credential container (`credentialType` `No type`, no payload). They also send the Holder-side `holderPid` instead of the holder DID.
  - `status` is required. The Issuer does not send an `ISSUED` message without credentials.
  - `CredentialOfferMessage`: each offered credential must have an `id`.
- The DCP Issuer resolves each requested credential ID to its `credentialsSupported` entry and issues that entry's `credentialType` with its `profile` (DCP §6.4.1, #413). Before, it guessed the type from the ID: an ID ending in `Credential` was used as the type, anything else became `MembershipCredential`. Profiles were also keyed by the guessed type, so the shipped `CompanyCredential` (`d5c77b0e-…`, `vc20-bssl/jwt`) was issued as a `MembershipCredential`. An unknown ID is rejected, at request time with 400 as before, and now also at generation time. IDs that share a credential type keep their own profile.
- DCP issuer metadata now matches the published IssuerMetadata schema (#414).
  - `credentialsSupported` is always emitted. An empty configuration yields `[]` instead of HTTP 500.
  - Every entry carries the five required properties: `credentialType`, `credentialSchema`, `offerReason`, `bindingMethods` and `profile`. `offerReason` was configured but never emitted, because `IssuerMetadata.CredentialObject` had no field for it.
  - The issuer refuses to start when a configured entry misses `id`, `credentialType`, `credentialSchema` or `offerReason`, or when two entries share an `id`.
  - Absent optional properties such as `issuancePolicy` are omitted instead of sent as `null`.
  - The `credential-metadata-configuration.properties` files fill the missing values: an `offerReason` for MembershipCredential, and an `id`, `offerReason`, `bindingMethods` and `profile` for OrganizationCredential. The issuer reads only the classpath copy; the copy under `ci/docker/issuer/config` is kept in step but is not loaded.
  - A test validates the metadata against the published schema, using the test-scoped dependency `com.networknt:json-schema-validator` 1.5.8, which is managed in the root `pom.xml`.
- The DCP Holder can request credentials with the shipped configurations (DCP §6.2, #416).
  - `dcp.issuer.location` is now the issuer DID in every config (connector main, test and TCK, CI Docker and TCK, and DCP e2e), instead of a URL. Three configs had the typo `htttp://`. The holder resolves the DID and discovers the Issuer Service from its DID document.
  - A value that is not a `did:web` DID is refused with an error naming the property, instead of `Invalid DID:web format`.
  - The connector's consumer and provider configs now trust that issuer DID (`dcp.trusted-issuers.*`). Before, they listed `did:web:localhost%3A8084`, so credentials from the local issuer were rejected.
  - The e2e issuer profiles now repeat the `IssuerService` id and type next to `issuer-location`. Spring Boot does not merge list entries across property files, so the issuer had advertised a service entry with no type.
  - A new e2e test covers `POST /api/v1/dcp/credentials/request`.
- **Security:** DCP Holder `POST /dcp/offers` now authenticates the Credential Issuer (DCP §6.6, §6.2, #406). Before, authentication was commented out, and for a sparse offer the holder built an `http://` URL from the offer's `issuer` and sent its own Self-Issued ID Token there, so any caller could make the holder call any host (SSRF) and capture a replayable token.
  - A missing or invalid Self-Issued ID Token gets 401. A valid token whose `sub` is not the offer `issuer`, or whose issuer is not trusted for any credential type in `dcp.trusted-issuers.*`, gets 403.
  - Sparse-offer metadata is fetched only from the `IssuerService` endpoint in the trusted issuer's DID document, with a token addressed to that issuer (`CredentialIssuanceClient.getIssuerMetadataOf()`). HTTPS for the discovered endpoint is #420.
  - New `IssuerTrustService.isTrustedIssuer(String)`: trusted for at least one credential type.
- DCP issuer documentation (`dcp/dcp-issuer/API.md`, `dcp/doc/quick_start.md`): approve, reject and key rotation are documented under the local administration API path `/api/issuer/...` (`/api/issuer/key/rotate`), with a note that authentication is not enforced yet (#405). `holderPid` is described as the Holder-side request ID (DCP §6.4.1), and credential request examples include `@context` and `type`. The non-existent `POST /issuer/requests` alias is removed, and the rejection body key is `reason` (not `rejectionReason`). Documentation only.

## [0.7.8-SNAPSHOT] - 26.10.2026. - Keycloak multi realm support

### Added
- Tenant isolation tests for every tenant-scoped endpoint: `CatalogApiTenantIsolationIT`, `NegotiationApiTenantIsolationIT`, `TransferApiTenantIsolationIT`, `AuditAndDashboardTenantIsolationIT` and `ProtocolTenantIsolationIT` (on `AbstractTenantIsolationIT`) check, with two real tenants, that a tenant admin gets its own data, never sees the other tenant's data in a list, gets not-found for the other tenant's ids on every read and action, cannot change it, cannot select it with a `tenantId` query parameter or `X-Tenant-Id`, sees dashboard numbers without the other tenant's data, and is refused on the super-admin APIs; the protocol routes check the same per route tenant. Matching unit tests cover the tenant-scoped lookups of the negotiation, transfer, agreement and catalog services.
- Unauthenticated `GET /public/tenant` endpoint exposing the name and realm of enabled tenants; tenant seed data now includes tenant realms.
- Seed data for Keycloak, containing five realm files: `platform`, `connector-admin`, `tenant-EngineeringA` and `tenant-EngineeringB` (the seeds used by tests and local setups) and `tenant-acme` (demo only, never used in tests).
Each realm has its own users, roles, and clients. The connector trusts only the tenant realm as the issuer of JWTs, so Keycloak integration tests that use platform or super-admin tokens fail until multi-issuer support is added.
- The seeded tenant realms (`tenant-EngineeringA`, `tenant-EngineeringB`, `tenant-acme`) add a `tenant_name` claim (`EngineeringA`, `EngineeringB`, `Acme`) to their tokens, the same value `INTERNAL` mode reads from the tenant record, so the UI shows the tenant name in `KEYCLOAK` mode too. `InitialDataSeedConsistencyTest` checks that each realm's `tenant_name` equals the tenant `name` in every seed file.
- Keycloak provisioning scripts in `scripts/keycloak/` (Admin REST API, re-runnable): `bootstrap-keycloak.sh` recreates the five seed realms of `ci/docker/keycloak_resources` with their users in a running Keycloak; `create-tenant-realm.sh` and `create-user.sh` create further tenant realms and users of the same shape.
- Added connector-admin realm for super-admin users, with a single user
- Added platform realm for machine-to-machine clients, with a single client
- Added `tenant-EngineeringB` seed realm (user `adminB` / `adminB@mail.com`, `tenant_id` `engineering-b`) for the second connector and multi-realm tests.
- Added tenant `acme` (realm `tenant-acme`) to `connector/src/main/resources/initial_data.json`; the `tenant-acme` users now carry `tenant_id` `acme` (was `tenant-acme`), so their tokens pass the tenant binding. `InitialDataSeedConsistencyTest` allows several tenants per seed file and checks the `tenant-acme` realm too.
- Trusted-issuer registry for `KEYCLOAK` mode (`TrustedIssuerRegistry`): the `platform` and `connector-admin` realms are static issuers and the `realm` of every enabled tenant is a dynamic issuer, looked up on every request, so tenant changes need no restart. The unverified `iss` only selects an issuer; unknown issuers get 401 without a network request. Signing keys come from each issuer's discovery document and JWKS (cached per issuer, refetched on an unknown `kid`). New properties `application.keycloak.base-url` (required in `KEYCLOAK` mode), `audience`, `platform-realm`, `admin-realm`, `discovery-connect-timeout` and `discovery-read-timeout`. See [D-ARC-004](doc/decisions/architecture/D-ARC-004-trusted-issuers-from-config-and-tenant-registry.md) and `doc/security.md`.
- Validation of `Tenant.realm` on `POST /api/v1/tenants` and `PUT /api/v1/tenants/{id}`: pattern `^[A-Za-z0-9._-]+$`, at most 255 characters, not `.` or `..`, not `master`, `platform` or `connector-admin` (case-insensitive) and unique across all tenants.
- `KC_HOSTNAME=http://localhost:8180` for Keycloak in `connector/docker-compose.yml`, so the `iss` of tokens matches `base-url`.
- `application.keycloak.platform-client-id` (default `dsp-connector-backend`, blank refused at startup): the `azp` a `platform` token must carry on protocol routes.
- `/internal/**` zone for the connector's own loopback calls, in `INTERNAL` and `KEYCLOAK` mode: its own security chain (`@Order(0)`), `ROLE_INTERNAL`, a token per call signed with a key generated at startup and held in memory (`InternalCallTokenIssuer`, 60 s lifetime, tenant in the `tenant_id` claim, `X-Tenant-Id` never read), loopback connections only (both the TCP peer and the local socket address must be loopback, so a forward-headers strategy, auto-enabled on Kubernetes, cannot fake it). Keycloak tokens never get `ROLE_INTERNAL`, and a tenant token with the realm role `INTERNAL` gets 401. `internal` is reserved as a tenant ID (case-insensitive; `POST /api/v1/tenants` answers 400). Routes: `POST /internal/v1/offers/validate`, `POST /internal/v1/agreements/{id}/enforce`, `GET /internal/v1/datasets/{id}/formats`, `GET /internal/v1/datasets/{id}/artifact`. The controllers are hidden from the OpenAPI documents. See `D-ARC-005` and `doc/security.md`.
- `M2mTokenUnavailableException`: when the outbound `platform` token cannot be obtained the connector logs an ERROR with the HTTP status and the OAuth `error` (never the secret or a token) and does not send the protocol call; the API call that triggered it fails with that reason (and the transfer or negotiation audit event records it).
- Dependency `io.swagger.core.v3:swagger-annotations-jakarta` 2.2.47 in `catalog` and `negotiation` (for `@Hidden`), managed in the root `pom.xml`.
- `doc/security.md`: protocol trust, outbound token, `/internal` zone, and M2M client secret delivery and rotation (environment variable from a secrets manager or Kubernetes Secret, what the log shows on failure, recovery without restart).
- Multi-issuer `/api/**` auth and tenant binding : the admin chain trusts tenant, `connector-admin` and `platform` issuers with per-realm rules (`IssuerTokenValidators`: `aud`, `azp`, allowed role, `tenant_id`). `connector-admin` super-admin tokens are accepted (`ROLE_SUPER_ADMIN`). New property `application.keycloak.ui-client-id` (default `keycloak-api`, blank refused): the `azp` of tenant and `connector-admin` tokens. See [D-ARC-006](doc/decisions/architecture/D-ARC-006-per-realm-role-allow-list-and-per-tenant-realm-credentials.md) and `doc/security.md`.
- Audit events `SECURITY_REALM_ROLE_VIOLATION` (a token with a valid signature carried a privileged role its realm may not grant; details `realm`, `issuerType`, `subject`, `path`) and `TENANT_DELEGATION` (a super-admin acted for a tenant with `X-Tenant-Id`; details `principal`, `targetTenantId`).
- Terraform now separates connector authentication (`auth_provider`) from Keycloak provisioning (`keycloak_mode`), with optional managed deployment using the existing realm seeds or integration with an externally managed Keycloak.

### Changed
- `INTERNAL` mode connector-to-connector token is minted locally : `JwtService.issueProtocolToken()` signs HS256 with `application.security.jwt.secret`; claims `sub` `connector`, `realm_access.roles` `["CONNECTOR"]`, `iat`, `exp` (access TTL) and `jti`; no `email`, `tenant_id` or `token_type`, no refresh token. `InternalProtocolTokenIssuer` (`tools`) replaces `ConnectorCredentialProviderImpl`, which logged in as `connector@mail.com`. It is cached in the `connector-m2m` slot of `M2mTokenCache` (a peer 401 evicts it) and audited with `M2M_TOKEN_ISSUED` (and `M2M_TOKEN_ISSUE_FAILED` on a signing failure). The protocol chain requires `ROLE_CONNECTOR` only, so the token gets 403 on `/api/**` and 401 on `/internal/**`. `InternalJwtAuthenticationFilter` uses `email` as principal name, or `sub` without one. Both connectors need the same `application.security.jwt.secret`. See `doc/security.md` (protocol token vs internal-call token).
- TCK: `TCKCompliance` sends `Bearer <minted token>`; `doc/tck/sample.tck.properties` has a Bearer placeholder. The old Basic header was the cause of 63 failures, all 401. With the token 65 cases run, 52 pass and 13 fail with no 401; the 13 are negotiation cases ending in "Timeout waiting for state" because the connector's outbound callbacks to the TCK mock consumer fail. Open follow-up, see `doc/tck/tck_compliancy.md`.
- Postman collection: the Protocol folder mints the protocol token in a pre-request script from the collection variable `PROTOCOL_JWT_SECRET` (dev default) into `PROTOCOL_INTERNAL_TOKEN` (`exp` +300 s) and sends it as Bearer on the Protocol Catalog, Negotiation and DataTransfer folders. Internal Authentication Login uses `admin@mail.com`; the newman `[C]/[P] Login - CONNECTOR` steps are removed.
- The tenant API may return `400` (invalid or reserved `realm`) and `409` (`realm` already used by another tenant).
- Interim trust scope (replaced by the entries below): the `KEYCLOAK` chain accepts tenant issuers only, so tokens from `platform` and `connector-admin` get 401 on every route until multi-issuer role checks are added. Tenant tokens must carry `aud` `dsp-true-connector` (`application.keycloak.audience`), and a tenant token whose `realm_access.roles` holds `SUPER_ADMIN` or `CONNECTOR` gets 401.
- Discovery and JWKS requests are bounded as a whole, body included, by `discovery-connect-timeout` plus `discovery-read-timeout`; the discovery response is capped at 256 KiB.
- Discovery and JWKS requests share one OkHttp client (`keycloakHttpClient`, `KeycloakHttpClientConfiguration`), derived from the shared `okHttpClient` bean with `newBuilder()`, so TLS trust is configured in one place (`OkHttpClientConfiguration`). It never follows redirects, uses `discovery-connect-timeout` and `discovery-read-timeout`, and has a call timeout of their sum. With `server.ssl.enabled=true` it trusts the `connector` SSL bundle truststore with OCSP checks, like the outbound token request, so an HTTPS Keycloak behind a private certificate authority works once that CA is in the connector truststore. With `server.ssl.enabled=false` it trusts all certificates and does not verify host names, like the other outbound clients in that mode, and logs a WARN at startup: an HTTPS Keycloak needs no certificate setup during development, but anyone between the connector and Keycloak can then serve signing keys and forge tokens. Deployments that added the Keycloak CA to the JVM truststore as a workaround and run with `server.ssl.enabled=true` must add it to the connector truststore. With `server.ssl.enabled=true` the connector truststore replaces the JVM truststore, so a Keycloak on a public-CA certificate needs that CA in the connector truststore too. `doc/security.md` has a new warning that HTTP mode (`server.ssl.enabled=false`) is insecure and untrusted.
- **Breaking:** with `server.ssl.enabled=true`, `application.keycloak.base-url` must be an `https` URL. The Keycloak client now refuses plain `http` in that mode (`CLEARTEXT communication not enabled for client`), like the other OkHttp calls; before, the JDK client allowed it. No shipped property file enables SSL, so only custom deployments are affected.
- The shared `okHttpClient` no longer follows redirects (`followRedirects(false)`, `followSslRedirects(false)`), in both SSL modes. A 3xx response is returned to the caller and treated as a failure. Before, a 307 or 308 resent the POST body to the `Location` host: the client secret of the outbound token request, or a protocol message; a 302 or 303 turned a protocol POST into a GET and could be reported as success. This applies to the Keycloak token request, protocol calls, internal calls and `downloadData`; an artifact URL that answers with a redirect now fails and must point to the final location.
- Seed realm `tenant-Engineering` renamed to `tenant-EngineeringA`; its user `admin` now carries `tenant_id` `engineering-a`. The `tenant_id` of a tenant realm user equals the `_id` of the tenant whose `realm` names that realm, never the realm name.
- Seeded tenants renamed: `engineering` / `Engineering` (and `engineering-provider`, `connector_a_tenant_id`) became `engineering-a` / `EngineeringA` with realm `tenant-EngineeringA`; `engineering-tenant-b` / `Engineering Connector B` and `connector_b_tenant_id` became `engineering-b` / `EngineeringB` with realm `tenant-EngineeringB`. Tenant route path segments change accordingly (`/engineering` is now `/engineering-a`), as do `application.tck.tenant.id` and the participantIds `urn:connector:engineering-a` and `urn:connector:engineering-b`. Documentation and the Postman collection and environment use the new ids.
- The rename is not migrated. On restart the connector upserts the seeded documents (same `_id`) into the new tenant and adds the new tenant next to the old one, while user-created data stays under the old tenant id and Keycloak keeps the old `tenant-Engineering` realm. Re-seed existing deployments from empty databases or migrate them by hand (see `doc/security.md`).
- Protocol routes in `KEYCLOAK` mode trust the `platform` issuer only and require `aud`, `azp` equal to `application.keycloak.platform-client-id` and the realm role `CONNECTOR`; tenant `ADMIN` and super-admin tokens now get 401 there. Failures return 401. The protocol chain has its own filter (`keycloakProtocolAuthenticationFilter`).
- The admin chain trusts tenant and `platform` issuers. `KeycloakRealmRoleConverter` is issuer-aware: a `platform` token gets `ROLE_CONNECTOR` only, so it gets 403 on `/api/**`, `/actuator/**` and `/env` (`/actuator/health` stays open); other realms never get `ROLE_CONNECTOR`. `ApiTenantContextFilter` sets no tenant for a `ROLE_CONNECTOR` principal and ignores `X-Tenant-Id` for it. `connector-admin` tokens are still rejected.
- Outbound connector-to-connector token (`KEYCLOAK` mode): the token endpoint is read from the discovery document of the `platform` realm (resolved on first use and again after a transport error, 404, 405 or 5xx from the token endpoint; a wrong secret or other OAuth client error does not trigger a new discovery request). The token is cached in `M2mTokenCache` under `keycloak-m2m:<client-id>@<token-endpoint>`, renewed 30 s before `exp`, separate from the `INTERNAL` mode cache, and evicted after a peer answers 401. After a secret rotation a cached token is used until it goes stale or a peer rejects it; then calls fail with a clear error until the configured secret matches Keycloak, with no restart needed afterwards.
- The Keycloak authentication filters are registered in the security chains only, no longer as global servlet filters.
- Postman collection: the `Keycloak` folder has one token request per realm, with `tenant_id` checks.
- Connector configurations (`connector/src/main/resources`, `ci/docker`, `terraform`): the stale logger `it.eng.tools.auth.AuthenticationCache` is now `it.eng.tools.auth.M2mTokenCache`.
- Breaking: `X-Tenant-Id` from a principal that is not a super-admin without a tenant now gets 403, in both modes. An `INTERNAL` mode tenant user that sent the header was ignored before; a client that always sends it must stop for tenant users. A super-admin naming an unknown or disabled tenant now gets 400 (it was accepted). Accepted delegations are audited (`TENANT_DELEGATION`).
- Breaking: tenant tokens need `azp` `keycloak-api` (`application.keycloak.ui-client-id`) and a `tenant_id` equal to the tenant that owns the realm; `connector-admin` and `platform` tokens must not carry `tenant_id`. `connector-admin` tokens also need `aud` and `azp` `keycloak-api` (they were rejected with 401 before).
- Breaking: a `platform` token with any other privileged realm role (`ADMIN`, `SUPER_ADMIN`, `INTERNAL`) now gets 401 and an audit event (the extra roles were dropped before). The same holds for any token with a privileged role its realm may not grant; the generic Keycloak `ROLE_<name>` mapping is removed and `KeycloakRealmRoleConverter` is a per-realm allow-list (tenant `ADMIN`, `connector-admin` `SUPER_ADMIN`, `platform` `CONNECTOR`).
- `ApiTenantContextFilter` takes the tenant from the `tenant_id` claim in both modes (it read `tenantId`, which Keycloak tokens do not carry). OpenAPI descriptions and `doc/security.md`, `doc/multi-tenant-user-guide.md`, `doc/architecture.md` document the rules.

### Fixed
- Startup now provisions buckets and credentials for every enabled MongoDB tenant before readiness, independently of optional mock-file upload. Missing tenant bucket names are derived as `<s3.bucketName>-<tenantId>` and persisted; provisioning failures prevent startup. When present, the optional mock file is uploaded to every enabled tenant's bucket.
- Tenant isolation: `GET /api/v1/negotiations` (`ContractNegotiationAPIService.findContractNegotiations`) returned negotiations of all tenants; it now filters by the current tenant, like transfers. `GET /api/v1/audit/{id}` (`AuditEventService.getAuditEventById`) now looks up the event within the current tenant only. The duplicate check on an incoming `ContractOfferMessage` and the transfer process lookup for usage-control enforcement (`AgreementService.isAgreementValid`) are scoped to the current tenant, so negotiations or transfers of another tenant on the same connector no longer collide. `GET /api/v1/artifacts` and `GET /api/v1/artifacts/{id}` (`ArtifactService.getArtifacts`) returned the artifacts of all tenants; they now return only the artifacts of the current tenant's datasets (`Artifact` has no tenant of its own). Artifacts not referenced by any dataset are no longer listed for a tenant user.
- Tenant isolation of catalog API request bodies (`CatalogTenantGuard`): a tenant could overwrite another tenant's catalog, dataset, data service or distribution by sending its `@id` on create (`POST /api/v1/catalogs`, `/datasets`, `/dataservices`, `/distributions`; saving is an upsert, so the document moved to the caller's tenant), and could link another tenant's documents into its own (`dataset`, `service`, `distribution` of a catalog, `distribution` of a dataset, `accessService` of a distribution, on create and on `PUT`) and read them back through the reference. Both are now rejected with 400 ("`<Type>` with id `<id>` cannot be used"); references to ids that do not exist are still accepted, and nothing changes without a tenant. See `catalog/doc/catalog.md`.
- Keycloak users no longer resolve to a `null` tenant, which made them see data of all tenants (cross-tenant visibility); the tenant now comes from `tenant_id`.
- `FieldEncryptionService` no longer logs the plaintext at debug level.
- Rejected Keycloak tokens are no longer logged at ERROR with the exception message; the log has the exception class and error codes only (DEBUG), and a realm role violation logs a WARN with the request path.

### Removed
- Breaking: the seeded `connector@mail.com` user (role `CONNECTOR`) is removed from every `initial_data` file. Anyone logging in as it (`POST /api/v1/auth/login`, Basic credentials in clients or TCK configurations) must switch to the minted protocol token. `InitialDataLoader` only upserts by `_id` and never deletes, so an existing database keeps the user until removed by hand; the connector no longer uses it.
- The `login-connector` example of `POST /api/v1/auth/login` in the OpenAPI document and `doc/openapi.md` (contract unchanged; the admin example stays). `ConnectorCredentialProviderImpl` (connector module) is deleted.
- `application.keycloak.backend.token-url` and the `dsp-connector` realm reference in the shipped connector configurations. Migration: delete the line (a leftover is ignored); the connector takes the token endpoint from `<base-url>/realms/<platform-realm>/.well-known/openid-configuration`. Make sure `client-id` and `client-secret` belong to a confidential client of the `platform` realm and deliver the secret through the environment (`APPLICATION_KEYCLOAK_BACKEND_CLIENT_SECRET`).
- `POST /api/v1/offers/validate` and `POST /api/v1/agreements/{id}/enforce` (404 now). They moved to `/internal/v1/...` and are not a public API. The UI did not use them.
- The `internal-service` token (`InternalServiceTokenIssuer`, `CredentialUtils.getAPICredentials()`, `InternalServiceAuthenticationProvider`), replaced by the internal-call token. `AuthenticationCache` and `AuthProvider` (replaced by `M2mTokenCache` and `KeycloakAuthenticationService`). Existing `INTERNAL` mode behavior of `/api/**` and the protocol routes is unchanged.
- `spring.security.oauth2.resourceserver.jwt.issuer-uri`, `spring.security.oauth2.resourceserver.jwt.jwk-set-uri`, `application.keycloak.admin.realm` and `application.keycloak.admin.server-url` are no longer read. Migration for `KEYCLOAK` deployments: set `application.keycloak.base-url` to the Keycloak URL as it appears in the token `iss` (and `KC_HOSTNAME` to match), optionally `audience`, `platform-realm` and `admin-realm`, give each tenant its `realm`, and delete the old properties. Startup fails without `base-url`.
- Breaking: the Keycloak user API. In `KEYCLOAK` mode the connector exposes no user endpoints: `GET /api/v1/users[/{email}]` answers 404 and users are created, listed and changed in Keycloak (Admin Console, Admin REST API or realm import). `KeycloakUserApiController`, `KeycloakUserService`, `KeycloakUserManagementCondition`, `UserManagementNotConfiguredException` and `UpstreamServiceException` (409/502 mappings) are deleted. `INTERNAL` mode keeps `UserAPIController` unchanged.
- The per-tenant realm credentials that only served the Keycloak user listing: `PUT` and `DELETE /api/v1/tenants/{id}/realm-credentials` (404 now), `Tenant.clientSecret`, the `credentialsConfigured` field of tenant responses, `RealmCredentialsValidator`, `RealmCredentialsRequest` and `RealmCredentialsChangedEvent`. A `clientSecret` already stored on a tenant document is ignored; remove it by hand if wanted.
- `application.keycloak.user-management` and `application.keycloak.user-management-client-id` are no longer read (delete them from existing configurations), and the `connector-user-reader` client is removed from the tenant seed realms. The Postman requests for realm credentials and Keycloak user listing are removed.
- Keycloak login proxy: in `KEYCLOAK` mode `POST /api/v1/auth/login`, `/refresh` and `/logout` no longer exist (`KeycloakAuthServiceImpl`, `KeycloakLoginProperties` and the `application.keycloak.login.*` properties are removed). The UI signs in to Keycloak directly with authorization code + PKCE and logs out through Keycloak, so the connector never handles user passwords or Keycloak refresh tokens; Keycloak's event log replaces the connector's login audit events in this mode. `PUT /api/v1/users/{id}/password` is not offered in `KEYCLOAK` mode either (users change passwords in Keycloak). `INTERNAL` mode keeps its `/api/v1/auth/*` routes and audit events unchanged. Existing `KEYCLOAK` deployments should delete `application.keycloak.login.*` from their configuration (the values are ignored). See [D-ARC-003](doc/decisions/architecture/D-ARC-003-no-login-proxy-in-keycloak-mode.md). This supersedes the `KEYCLOAK` part of the earlier "Unified `/api/v1/auth/*` contract" entry.

## [0.7.6-SNAPSHOT] - 21.10.2026. - Release process fix

### Changed
- Updated release.yml script to do merge commit from main to develop after release process to avoid merge conflict later, when performing release (develop -> main)
- Keycloak seed realms in `ci/docker/keycloak_resources` are split by purpose: `platform` (one machine-to-machine client `dsp-connector-backend` with `CONNECTOR`, client credentials grant, used by every connector deployment; it replaces `dsp-connector-consumer-backend` / `dsp-connector-provider-backend` in all connector configs and the Postman environment), `connector-admin` (super-admin `superadmin@mail.com` with `SUPER_ADMIN`, no tenant) and `tenant-Engineering` (tenant admin with `ADMIN`). Keycloak integration tests import these three realms and take each token from its own realm. The connector still trusts a single issuer (the tenant realm), so tests that use platform or super-admin tokens fail until multi-issuer support is added.
- Keycloak seed realms no longer contain exported signing keys (private keys were readable by anyone with the repository); Keycloak generates new keys for each realm on import. `tenant-acme` (live demo realm) now uses only the `ADMIN` role and the same `connector-audience` scope and UI client settings as `tenant-Engineering`.

## [0.7.5] — Access token user claims

### Changed
- INTERNAL-mode access tokens now carry the claims the UI reads: `sub` (user id), `given_name`, `family_name`, `email`, `realm_access.roles` (e.g. `ADMIN`) and, for a user with a tenant, `tenant_id` and `tenant_name`. They replace the former top-level `roles` and `tenantId` claims.

## [0.7.4] — Swagger API Documentation

### Added
- Swagger UI and OpenAPI 3.0 JSON dependency
- springdoc-openapi-starter-webmvc-ui.version = 2.8.17 aligned with SpringBoot 3 used in project
- properties for enabling Swagger UI and OpenAPI JSON endpoint
- Enabled public Swagger UI/OpenAPI documentation only in the Docker and Terraform demo configurations; other profiles remain disabled by default.
- Added YAML-backed OpenAPI descriptions and generated JSON request examples for negotiation, agreement, transfer, and FTP management operations.
- Added tenant, user, authentication, audit, properties, dashboard, and version OpenAPI documentation with build-generated administration request examples.
- Added [doc/openapi.md](doc/openapi.md) with the Swagger group walkthrough, configuration switches, example usage, and tenant-scope security caveat.

### Fixed
- Scoped JSON request media-type constraints to body-bearing catalog API methods so bodyless GET and DELETE requests do not require a `Content-Type` header.
- Scoped JSON request media-type constraints on negotiation and FTP APIs to non-GET methods so bodyless GET requests do not require a `Content-Type` header.
- Scoped JSON request media-type constraints on administration API methods with request bodies so bodyless GET requests do not require a `Content-Type` header.
- Documented catalog management JSON request bodies as structured JSON and aligned generated example filenames with the OpenAPI example references, so Swagger UI can prefill request examples.
- Swagger groups now include only YAML-documented operations and use their documented tags without duplicate generated controller sections.
- Swagger groups no longer display empty tag sections for endpoints belonging to the other group.

## [0.7.2] — Dashboard Metrics API

### Added
- Dashboard admin API endpoints for `/api/v1/dashboard/summary`, `/api/v1/dashboard/runtime`, `/api/v1/dashboard/negotiations`, `/api/v1/dashboard/transfers`, and `/api/v1/dashboard/events`.
- Metric services across modules: `DashboardMetricsService` and `RuntimeMetricsService` in `connector`, `NegotiationMetricsService` in `negotiation`, `TransferMetricsService` in `data-transfer`, and `AuditEventMetricsService` in `tools`.
- `ApiEndpoints` constants for dashboard routes: `DASHBOARD_V1`, `DASHBOARD_RUNTIME_V1`, `DASHBOARD_NEGOTIATIONS_V1`, `DASHBOARD_TRANSFERS_V1`, `DASHBOARD_EVENTS_V1`, and `DASHBOARD_SUMMARY_V1`.
- `doc/dashboard-metrics.md` documenting the dashboard metrics backend contract and `DashboardMetricsAPIIT` integration coverage for the summary endpoint.
- **Per-tenant breakdown (`byTenant`) in dashboard metrics** — superadmin users requesting dashboard data without a tenant scope now receive per-tenant metric slices via a new `byTenant` field on `NegotiationSnapshotMetrics`, `TransferSnapshotMetrics`, and `HistoricalEventMetrics`. The `byTenant` field contains a list of `{ tenantId, tenantName, metrics }` entries, one per registered tenant (including disabled tenants), zero-filled for tenants with no data. Tenant-scoped requests always have `byTenant = null`.
  - `NegotiationMetricsService`: Added per-tenant aggregation with `$group` by `(role, state, tenantId)` and `buildByTenant()` method.
  - `TransferMetricsService`: Updated all five `$facet` sub-pipelines to include `tenantId` grouping; added `buildByTenant()` method and helper records (`TenantCount`).
  - `AuditEventMetricsService`: Added four parallel aggregation methods with tenant-aware grouping (`*WithTenant`); added `buildByTenant()` method and helper records (`TenantKeyCount`, `TenantTimeBucketCount`, `TenantCount`).
  - `DashboardMetricsControllerTest` and `DashboardMetricsServiceTest`: Added end-to-end verification that `byTenant` flows correctly through the orchestration layer for superadmin (populated) and tenant-scoped (null) scenarios.
- Updated `doc/dashboard-metrics.md` with "Per-tenant breakdown (`byTenant`)" section documenting structure, request/response examples, and tenant-scoped behavior.

### Fixed
- **Dashboard metrics aggregation for super-admin scope** — Fixed duplicate key issue in `NegotiationMetricsService` and `TransferMetricsService` when tenantId=null (super-admin request). Previously, metrics returned duplicate keys with per-tenant counts instead of aggregating to a single summed count.
  - `NegotiationMetricsService.getCountsByRoleAndState()` and `getCountsByState()` now accept `tenantId` parameter and aggregate counts by key using `Collectors.groupingBy()` when tenantId is null.
  - `TransferMetricsService.getCounts()` now accepts `tenantId` parameter; added `aggregateCountsByKey()` helper method to sum counts for identical keys in super-admin scope. Affects `byRoleAndState` and `byFormat` fields.
  - `TransferMetricsService.getCountByKey()` now accepts and uses `tenantId` parameter.
  - Aggregation pattern aligns with the already-correct implementation in `AuditEventMetricsService`.
  - Updated `doc/dashboard-metrics.md` with new "Metrics Aggregation Pattern" section explaining the per-tenant vs. super-admin distinction and showing implementation examples.
  - All 284 existing unit and integration tests pass; no regressions.

## [0.7.1] - 10.09.2026 - RustFS - MinIO replacement

### Changed
- replaced MinioTestContainer with GenericContainer running RustFS image for integration tests
- replaced MinIO Terraform deployment and service resources with RustFS, preserving S3 API and console ports

## [0.7.0] - 10.09.2026 - Multi-Tenant Support

- **Updated java from 17 to 21**

### Added
- **TB1 — Tenant Bucket Credential Request Contract & Verification**
  - `TenantBucketCredentialsRequest` (`tools`) — a request-only carrier for optional `bucketName`/`accessKey`/`secretKey`/`verifyConnection` fields, never persisted and never returned from any controller.
  - `BucketProvisioningMode` (`AUTOMATIC`/`EXISTING_BUCKET`/`EXTERNAL_CREDENTIALS`) and `BucketProvisioningModeResolver` (`tools`) — classify the optional fields above into one of the three valid provisioning modes, or reject invalid combinations with `IllegalArgumentException`.
  - `BucketConnectionVerificationService` (`tools`) — verifies candidate external bucket credentials against S3/MinIO via a `HeadBucket` probe, with no persistence side effects, backing the opt-in `verifyConnection` pre-flight check. See [tools/doc/tenant-s3-provisioning.md](tools/doc/tenant-s3-provisioning.md#bring-your-own-bucket-foundation-tb1).
- **TB2 — Tenant Creation Bring-Your-Own-Bucket Onboarding**
  - `POST /api/v1/tenants` now accepts optional `bucketName`/`accessKey`/`secretKey`/`verifyConnection` fields via `TenantCreateRequest`, and routes to `TenantService.saveTenant(Tenant, TenantBucketCredentialsRequest)`.
  - `TenantService.saveTenant(...)` now resolves `BucketProvisioningMode`:
    - `AUTOMATIC`: keeps existing `dsp-{tenantId}` derivation and `ensureBucketCredentials` provisioning.
    - `EXISTING_BUCKET`: uses supplied `bucketName` and reuses `ensureBucketCredentials(bucketName)`.
    - `EXTERNAL_CREDENTIALS`: persists supplied credentials with `BucketCredentialsService` and skips auto-provisioning.
  - `verifyConnection=true` in external-credentials mode now enforces a pre-persistence bucket connectivity check through `BucketConnectionVerificationService`; failed verification rejects creation with HTTP 400 and no tenant/credentials persistence.
  - Added unit coverage for all three modes, conflict handling, and both `verifyConnection` outcomes (`TenantServiceTest`, `TenantCreateRequestTest`, `TenantAPIControllerTest`), plus end-to-end `TenantAPIIT` coverage for automatic, existing-bucket, external-credentials, verification success/failure, and bucket-conflict scenarios.
- **TB3 — Tenant Update Bucket Rotation/Migration**
  - `PUT /api/v1/tenants/{id}` now accepts optional `bucketName`/`accessKey`/`secretKey`/`verifyConnection` fields via `TenantUpdateRequest` and routes through `TenantService.updateTenant(id, updates, credentialsRequest)`.
  - `TenantService.updateTenant(...)` now resolves `BucketProvisioningMode` and supports:
    - ordinary update (`AUTOMATIC`) with unchanged bucket/credentials,
    - bucket reconfirm or migration (`EXISTING_BUCKET`) with ownership-conflict checks excluding the tenant being updated,
    - credential rotation or migration (`EXTERNAL_CREDENTIALS`) with optional `verifyConnection=true` pre-check.
  - `BucketCredentialsService.saveBucketCredentials(...)` now carries forward the stored `@Version` on repeated writes to the same bucket, so sequential credential rotations update the existing document instead of failing on duplicate-key insert.
  - `TENANT_UPDATED` audit details now include `changeType` (`ORDINARY_UPDATE`, `CREDENTIALS_ROTATED`, `BUCKET_MIGRATED`).
  - Added unit and integration coverage for update-path reconfirm/migration/rotation flows, verification failures with no partial persistence, and double-rotation regression.
- **User Management API refactor**
  - Replaced the single `UserDTO` request payload with dedicated, validation-enforced request models:
    - `UserCreateRequest` — first name, last name, e-mail, password, and optional `tenantId`; role is inferred automatically (`ADMIN` when `tenantId` is present, `SUPER_ADMIN` otherwise).
    - `UserUpdateRequest` — partial update of first name, last name, e-mail, password, and `enabled` flag (super-admin only).
    - `UserNamesUpdateRequest` — self-service first/last name update.
    - `UserPasswordUpdateRequest` — self-service password change with current-password verification.
  - Added `UserCurrentUserResponse` for `GET /api/v1/users/me`, returning first name, last name, e-mail, `tenantId`, and role.
  - Added `GET /api/v1/users/{id}` to retrieve a single user by technical id.
  - Replaced `GET /api/v1/users/{email}` with paginated, filterable `GET /api/v1/users` supporting page, size, sort, and dynamic field filters; `CONNECTOR` service-account users are always excluded from results.
  - Renamed `PUT /api/v1/users/{id}/update` to `PUT /api/v1/users/{id}/updateNames` and limited it to first/last name changes.
  - `PUT /api/v1/users/{id}/password` now requires the current password in `password` and the new password in `newPassword`.
  - `UserAPIController` (renamed from `UserApiController`) now returns HATEOAS paginated responses via `PlainUserAssembler` and `PagedResourcesAssembler`.
  - Added `UserNotFoundException` and dedicated `UserAPIAdvice` for consistent 404 error mapping.
  - Updated unit and integration tests (`UserServiceTest`, `UserAPIControllerTest`, `UserIT`) and removed the obsolete e-mail lookup tests from the Postman / Newman API suites.
- **MT1 — Tenant & User Lifecycle Foundation**
  - `TenantService.saveTenant()` now auto-generates a **UUID** as the tenant ID; any caller-supplied `id` is ignored. `callbackAddress` is derived programmatically as `${application.callback.address}/{id}` — any caller-supplied `callbackAddress` is also ignored.
  - `UserDTO` has a new `tenantId` field. When provided, `UserService.createUser()` validates that the referenced tenant exists and is enabled before persisting the user; users are stored with their `tenantId` linked.
  - `ROLE_SUPER_ADMIN` users are exempt from tenant-existence validation and may be created without a `tenantId`.
  - **Keycloak mode user registration** — `KeycloakUserService` and `KeycloakUserApiController` added. When `application.auth.provider=KEYCLOAK`, `POST /api/v1/users` delegates to the Keycloak Admin REST API (`POST /admin/realms/{realm}/users`) using the service account client credentials. Requires `application.keycloak.admin.server-url` and `application.keycloak.admin.realm` properties.
  - ADR [D-TEC-001](doc/decisions/technical/D-TEC-001-keycloak-user-registration.md) — documents the Keycloak user-registration design rationale.
- **MT2 — Security & Access Control Hardening**
  - `ROLE_SUPER_ADMIN` is now required for `/api/v1/users/**` and `/api/v1/properties/**` in both `BASIC` and `KEYCLOAK` authentication modes. Previously only `/api/v1/tenants/**` was restricted to `ROLE_SUPER_ADMIN`; `ROLE_ADMIN` users could access user and property management endpoints, creating a privilege-escalation gap.
  - Integration tests added covering SUPER_ADMIN access (200) and ROLE_ADMIN denial (403) for all three restricted endpoint prefixes in both auth modes. DISABLED mode is explicitly verified as permit-all for all three endpoints.
  - **ROLE_ADMIN self-service user management** — `ROLE_ADMIN` users may now call `GET /api/v1/users/me` (own profile), `PUT /api/v1/users/{id}/update` (own name), and `PUT /api/v1/users/{id}/password` (own password) without requiring `ROLE_SUPER_ADMIN`. All other user-management endpoints remain restricted to `ROLE_SUPER_ADMIN`.
  - **Role enum cleanup** — `Role` enum values renamed from `ROLE_ADMIN`/`ROLE_USER`/`ROLE_CONNECTOR`/`ROLE_SUPER_ADMIN` to `ADMIN`/`USER`/`CONNECTOR`/`SUPER_ADMIN`. `authorityName()` helper added to produce the Spring Security `ROLE_`-prefixed authority string. `User.getAuthorities()` now calls `role.authorityName()`. All inline `"ROLE_*"` string literals removed from production and test code.
  - **Tenant.participantId immutability** — `TenantService.updateTenant()` no longer accepts a new `participantId` from the request body; any supplied value is silently ignored and the stored `participantId` is always preserved after tenant creation.
- **MT3 — Per-Tenant Data Isolation**
  - **S3 bucket auto-derivation** — `TenantService.saveTenant()` now auto-derives the S3 bucket name as `dsp-{tenantId}` when `bucketName` is not supplied in the request body. The derived bucket is provisioned via `S3BucketProvisionService.ensureBucketCredentials()` before the tenant document is persisted. See [tools/doc/tenant-s3-provisioning.md](tools/doc/tenant-s3-provisioning.md).
  - **MongoDB compound startup indexes** — seven collections (`catalogs`, `datasets`, `contract_negotiations`, `transfer_process`, `agreements`, `audit_events`, `application_properties`) receive `(tenantId, _id)` compound indexes at application startup via `InitialDataLoader.createCompoundIndexes()`. Index creation is idempotent. See ADR [D-TEC-005](doc/decisions/technical/D-TEC-005-programmatic-startup-indexes.md).
  - **Cross-tenant isolation integration test** — `CrossTenantIsolationIT` verifies that catalog, dataset, and data-service resources owned by one tenant are not accessible to a different tenant.
  - ADR [D-TEC-005](doc/decisions/technical/D-TEC-005-programmatic-startup-indexes.md) — programmatic startup index creation rationale.
  - ADR [D-TEC-006](doc/decisions/technical/D-TEC-006-dbref-tenant-filter-mitigation.md) — @DBRef tenant-filter limitation and service-layer mitigation.
- **MT4 — Cross-Tenant Transfer & Integration**
  - **Async tenant context propagation** — `TenantContextTaskDecorator` (`tools`) propagates `TenantContextHolder` from the submitting thread to worker threads on every executor/scheduler that runs outside the HTTP request thread: the async Spring event executor, the negotiation retry scheduler, and the data-transfer `httpPullTransferExecutor`, `httpPushTransferExecutor`, and `transferTaskScheduler` beans. See [data-transfer/doc/data-transfer.md](data-transfer/doc/data-transfer.md#async-tenant-context-propagation).
  - `CrossTenantTransferIT` — end-to-end integration test proving that a single connector instance running one tenant as provider and another as consumer completes automatic contract negotiation plus an HTTP-PULL transfer, using the `/{tenantId}/` protocol routing introduced in MT2.
  - DSP TCK compliance re-verified at 65/65 with `/{tenantId}/` protocol routing in place.
  - ADR [D-TEC-007](doc/decisions/technical/D-TEC-007-s3-admin-key-http-push-temp-user.md) — documents the accepted risk of using the S3 admin key for HTTP-PUSH temporary MinIO IAM user creation, since MinIO does not support delegated IAM user creation.
- **AUTH1-4 — Unified backend-mediated authentication & JWT login (#281)**
  - **Unified `/api/v1/auth/*` contract** — `AuthController` exposes `POST /api/v1/auth/login`, `POST /api/v1/auth/refresh`, and `POST /api/v1/auth/logout` for both `KEYCLOAK` and `INTERNAL` authentication modes, so no client ever calls Keycloak or mints credentials directly. In `KEYCLOAK` mode, `KeycloakAuthServiceImpl` proxies the request to Keycloak's token endpoint using the public UI client (`application.keycloak.login.*`, resource-owner-password-grant). In `INTERNAL` mode, `InternalAuthServiceImpl` issues/refreshes/revokes self-signed JWTs backed by MongoDB users and `RefreshTokenStore`. Both modes return the same `LoginResponse` shape.
  - **`INTERNAL` mode end-to-end JWT** — admin (`/api/**`) and protocol (`/connector/**`, `/catalog/**`, `/negotiations/**`, `/transfers/**`) endpoints in `INTERNAL` mode are now authenticated via `InternalJwtAuthenticationFilter` (Bearer JWT), not raw HTTP Basic.
  - **Connector-to-connector M2M** — `ConnectorCredentialProvider` / `ConnectorCredentialProviderImpl` (`connector`) obtain an M2M JWT for the seeded `ROLE_CONNECTOR` service account via `AuthService.login(...)`, used by `CredentialUtils.getConnectorCredentials()` when running in `INTERNAL` mode.
  - **Internal-service M2M** — new `InternalServiceTokenIssuer` (`tools`) replaces `InternalAuthenticationService`, minting a correctly-scoped `ROLE_ADMIN` JWT for inter-module calls without embedding `application.security.jwt.secret` in any JWT claim.
  - **`M2mTokenCache`** (`tools`) — shared cache for both M2M token flows above; proactively refreshes ~30s before expiry and is invalidated automatically on an HTTP 401 retry in `OkHttpRestClient`.
- **Expanded audit event coverage — authentication, user management, and catalog admin CRUD**
  - **22 new + 2 reactivated `AuditEventType` constants** — `APPLICATION_LOGIN`/`APPLICATION_LOGOUT` are reactivated and paired with new `APPLICATION_LOGIN_FAILED`/`APPLICATION_LOGOUT_FAILED`/`APPLICATION_TOKEN_REFRESHED`/`APPLICATION_TOKEN_REFRESH_FAILED`/`M2M_TOKEN_ISSUED`/`M2M_TOKEN_ISSUE_FAILED` events; `USER_CREATED`/`USER_UPDATED`/`USER_PASSWORD_CHANGED`; and 13 catalog-admin CRUD events across Catalog, Dataset, Artifact, DataService, and Distribution (`*_CREATED`/`*_UPDATED`/`*_DELETED`/`ARTIFACT_UPLOADED`).
  - **Authentication events** — `AuthController` now publishes an audit event for every `login`/`refresh`/`logout` call, both on success and on `AuthenticationException` failure, in both `INTERNAL` and `KEYCLOAK` modes; the failure path always rethrows the original exception unchanged so existing 401/500 error mapping is untouched. Events record the active `application.auth.provider` and, for login, the attempted email.
  - **M2M token events** — `ConnectorCredentialProviderImpl.issueConnectorToken()` publishes `M2M_TOKEN_ISSUED`/`M2M_TOKEN_ISSUE_FAILED`, surfacing a previously-silent connector-to-connector authentication failure mode.
  - **User CRUD events** — `UserService.createUser()`/`updateUser()`/`updatePassword()` publish `USER_CREATED`/`USER_UPDATED`/`USER_PASSWORD_CHANGED` on success.
  - **Catalog admin CRUD events** — `CatalogService.updateCatalog()`/`deleteCatalog()`, `DatasetService.saveDataset()`/`updateDataset()`/`deleteDataset()`, `ArtifactService.uploadArtifact()`/`deleteArtifact()`, `DataServiceService.saveDataService()`/`updateDataService()`/`deleteDataService()`, and `DistributionService.saveDistribution()`/`updateDistribution()`/`deleteDistribution()` now publish the corresponding audit event via `AuditEventPublisher`. `CatalogService.saveCatalog()` is deliberately not audited since it is an internal helper reused by every dataset/data-service/distribution mutation.

### Changed
- **MT1** — `POST /api/v1/tenants`: `id` and `callbackAddress` in the request body are now ignored (server-generated). See [connector/documentation/users.md](connector/documentation/users.md) for the updated API reference.
- **MT1** — `POST /api/v1/users`: `tenantId` field added to the request body.
- **MT2** — `ConnectorSecurityConfig`: hardcoded role strings `"SUPER_ADMIN"`, `"ADMIN"`, `"CONNECTOR"` replaced with constants derived from the `it.eng.connector.model.Role` enum. This makes the Role enum the single source of truth for all role names in the security configuration.
- **MT2** — `TenantService.updateTenant()`: `participantId` is now immutable — any value in the request body is silently ignored. The stored `participantId` is always preserved after tenant creation.
- **MT3** — `POST /api/v1/tenants`: `bucketName` is now optional; the server auto-derives `dsp-{tenantId}` when absent. See [tools/doc/tenant-s3-provisioning.md](tools/doc/tenant-s3-provisioning.md).
- **MT3** — `CatalogService`: three update-helper methods (`updateCatalogDatasetAfterSave`, `updateCatalogDataServiceAfterSave`, `updateCatalogDistributionAfterSave`) now assert tenantId consistency before writing cross-document references, rejecting cross-tenant links with HTTP 404.
- **MT3** — `CatalogRepository`: `findCatalogByDatasetId` and `findCatalogByDataServiceId` are supplemented with tenantId-scoped variants (`findCatalogByDatasetIdAndTenantId`, `findCatalogByDataServiceIdAndTenantId`) used by the service-layer guards.
- Updated policy enforcement and contract negotiation to use the tenant-scoped `AgreementRepository.findAgreementByIdAndTenantId` instead of the non-tenant-scoped `findAgreementById` to prevent cross-tenant agreement lookups.
- **AUTH1-4** — `AuthenticationMode.BASIC` renamed to `AuthenticationMode.INTERNAL`; `application.auth.provider=BASIC` is now `application.auth.provider=INTERNAL`. All `BASIC`-mode behavior (MongoDB-backed users, `/api/v1/users/**` availability, password strength enforcement) is preserved under the new name — only credential presentation changed, from HTTP Basic to a self-issued Bearer JWT obtained via `/api/v1/auth/login`.
- **AUTH1-4** — `terraform/app-resources/connector_a_resources/application.properties` and `connector_b_resources/application.properties`: `application.security.jwt.secret` default values are now identical across both files (previously mismatched, which silently broke cross-connector JWT trust when both connectors ran in `INTERNAL` mode via Terraform-provisioned deployments).

### Security

- **MT2 — SUPER_ADMIN access control** — Restricted `/api/v1/users/**` and `/api/v1/properties/**` to `ROLE_SUPER_ADMIN` in both `BASIC` and `KEYCLOAK` authentication modes. `ROLE_ADMIN` users now receive HTTP 403 on these endpoints, closing a privilege-escalation path where tenant admins could previously manage users or modify global runtime properties across all tenants. Only `/api/v1/tenants/**` was previously restricted; this hardens the full management surface.
- **AUTH1-4 — Internal-service JWT secret leak (#281 / #297)** — The previous `InternalAuthenticationService` passed the raw `application.security.jwt.secret` value into the JWT `email` claim when minting internal-service M2M tokens. Since JWT payloads are base64url-encoded, not encrypted, every internal-service token leaked the shared secret in cleartext to any recipient. Fixed by replacing it with `InternalServiceTokenIssuer`, which mints a token with `email="internal-service"` and never embeds `application.security.jwt.secret` in any claim. Covered by a regression test asserting the minted token's `email` claim is never the configured secret.
- **Multi-tenant foundation** — `Tenant` model, `TenantRepository`, `TenantService`, `TenantContextHolder` (ThreadLocal + MDC), `TenantAPIController` for full tenant lifecycle management via `/api/v1/tenants`.
- `TenantAwareProtocolController` — abstract base class for all DSP protocol controllers; resolves the `{tenantId}` path variable and sets `TenantContextHolder` before any request processing.
- `ApiTenantContextFilter` — sets tenant scope for management API requests from the authenticated user's `tenantId`; super-admins may override with `X-Tenant-Id` header.
- `TenantContextClearingInterceptor` — clears `TenantContextHolder` after each request to prevent ThreadLocal leaks.
- `ROLE_SUPER_ADMIN` — cross-tenant access role; users without a tenant restriction see data across all tenants.
- `InitialDataLoader.ensureEngineeringTenant()` — bootstraps a default `engineering` tenant on startup; connector refuses to start if no enabled tenant exists.
- Audit event types `TENANT_CREATED`, `TENANT_DELETED`, `TENANT_ENABLED`, `TENANT_DISABLED`, `TENANT_NOT_FOUND`.
- `tenantId` field added to `Catalog`, `Dataset`, `Distribution`, `DataService`, `Artifact`, `ContractNegotiation`, `Agreement`, and `TransferProcess` models; field is `@JsonIgnore` so it is transparent to DSP protocol messages.
- Tenant-scoped repository query methods (`findByIdAndTenantId`, `findAllByTenantId`, etc.) for all tenant-aware collections.
- **DSP protocol endpoint URL prefix** — all protocol endpoints now require `/{tenantId}/` prefix:
  - Catalog: `/{tenantId}/catalog/request`
  - Negotiations: `/{tenantId}/negotiations`, `/{tenantId}/consumer/negotiations/...`
  - Transfers: `/{tenantId}/transfers/request`, `/{tenantId}/consumer/transfers/...`
- `tenantId` propagation through the async `InitializeTransferProcess` event so data transfer initialization on worker threads receives the correct tenant context.
- MDC `tenantId` field in all log output (all `logback.xml` files updated).
- `doc/multi-tenant-user-guide.md` — operator and user manual.
- `doc/multi-tenant-technical.md` — developer and architecture reference.

### Changed
- All DSP protocol controllers now extend `TenantAwareProtocolController` and include `tenantId` as first path variable and method parameter.
- `ConnectorSecurityConfig` security matchers updated to cover `/{tenantId}/` prefixed patterns.
- `initial_data.json` — all seed catalog, dataset, distribution, data-service, and artifact entries include `"tenantId": "engineering"`.

### Fixed
- **#277 — Agreement `_id` collision across tenants** — `Agreement` now has its own tenant-independent MongoDB technical primary key (`technicalId`, `@Id`), separate from the shared DSP protocol `id`. Previously `Agreement.id` (which is legitimately shared between a provider's and a consumer's local copies of the same agreement) was used directly as the MongoDB `_id`, so when both connectors ran against the same MongoDB instance the second party's save silently overwrote the first party's document.
  - `agreements` collection now has a unique compound index on `(tenantId, id)` instead of `(tenantId, _id)`.
  - `AgreementRepository.findAgreementById(String id)` added for non-tenant-scoped lookups by the protocol `id` (distinct from the inherited `findById`, which now queries the technical id).
  - `AgreementAPIService.enforceAgreement()` and `PolicyEnforcementPoint.enforcePolicy()` updated to resolve `Agreement`/`ContractNegotiation` references using the appropriate id (protocol `id` vs. technical id) instead of assuming the two always matched.
  - New integration test `AgreementCrossTenantIT` covers persisting and enforcing agreements that share the same protocol `id` across two tenants.

### Removed
- Removed redundant PathVariable name from controllers

## [0.6.13-SNAPSHOT] - 22.07.2026.

### Added
- Apache2 license file to root directory.

## [0.6.12-SNAPSHOT] - 25.06.2026.

### Added
- Added files for agentic development approach

## [0.6.11-SNAPSHOT] - 16.04.2026.

### Added
- `TransferProcess.isDownloadInProgress` — new boolean field persisted to MongoDB and exposed in plain API responses, enabling the frontend to drive a download spinner. Includes crash recovery via `@PostConstruct resetStaleDownloadingFlags()` in `DataTransferAPIService` that resets stale `isDownloadInProgress=true` records left behind by a previous crash or restart.

### Changed
- `DataTransferAPIService.downloadData()` — replaced the in-memory `ConcurrentHashMap<String, CompletableFuture<Void>> activeTransfers` concurrent-download guard with the new DB-backed `isDownloadInProgress` flag. The flag is now visible to the frontend and survives server restarts; concurrent requests are rejected via Spring Data MongoDB `@Version` optimistic locking (`OptimisticLockingFailureException`).
- `TemporaryBucketUserService.deleteTemporaryUser()` — IAM user is now deleted before the policy; Minio rejects policy deletion with `XMinioIAMPolicyInUse` when the policy is still attached to a user, so removing the user first releases the attachment and allows the subsequent policy deletion to succeed.

## [0.6.10-SNAPSHOT] - 02.04.2026.

### Added
- `ConnectorSecurityConfig` — unified Spring Security configuration with three ordered `SecurityFilterChain` beans (admin / protocol / default), replacing the previous dual-config approach (`WebSecurityConfig` + `KeycloakSecurityConfig`).
- `BASIC` authentication mode — HTTP Basic Auth backed by MongoDB `UserService`; active when `application.auth.provider=BASIC`.
- `BasicAuthenticationModeCondition`, `BasicOrDisabledAuthenticationModeCondition`, `DcpEnabledCondition` — new condition classes for conditional bean loading.
- `DcpAuthenticationFilter` — pass-through stub for future Decentralized Claims Protocol (DCP) integration; activated via `application.auth.dcp.enabled=true`.

### Changed
- `AuthenticationMode` enum now contains `KEYCLOAK | BASIC | DISABLED`; LEGACY mode removed.
- `AuthenticationModeResolver` — added BASIC mode resolution, `isDcpEnabled()`, startup validation that rejects `DISABLED + dcp.enabled=true`; defaults to `KEYCLOAK` when no property is set.
- `AuthenticationCache` — removed DAPS dependencies, fixed thread-safety (volatile fields, return inside synchronized block).
- `UserService` and `UserApiController` — switched condition from `NonKeycloakAuthenticationModeCondition` to `BasicOrDisabledAuthenticationModeCondition`; active in BASIC and DISABLED modes only.
- Protocol endpoint authentication failures now return DSP-compliant JSON error responses in all auth modes (via `DataspaceProtocolEndpointsAuthenticationEntryPoint` hooked into `httpBasic`).
- `doc/security.md` and `KEYCLOAK_INTEGRATION_COMPLETE_SUMMARY.md` updated to reflect current architecture.

### Removed
- `WebSecurityConfig` and `KeycloakSecurityConfig` — replaced by `ConnectorSecurityConfig`.
- All DAPS authentication classes: `DapsAuthenticationService`, `DapsAuthenticationProperties`, `DapsCertificateProvider`.
- LEGACY authentication mode and associated filter classes: `JwtAuthenticationFilter`, `JwtAuthenticationProvider`, `JwtAuthenticationToken`, `DataspaceProtocolEndpointsAuthenticationFilter`.
- `LegacyAuthenticationModeCondition`, `NonKeycloakAuthenticationModeCondition`.
- DAPS SSL bundle configuration (`spring.ssl.bundle.jks.daps.*`) from all property files (consumer, provider, CI, TCK, Terraform).
- Removed md files for authentication plan, breakdown and implementation steps.

## [0.6.9-SNAPSHOT] - 27.03.2026.

### Added
- Integration and unit tests for `TemporaryBucketUserService` covering bucket creation, user credential lifecycle, and policy attachment.
- Unit tests (`InitialDataLoaderTest`) and integration tests (`InitialDataLoaderIT`) for `InitialDataLoader`, covering seed data loading, duplicate skipping, missing-file graceful skip, MongoDB/S3 failure resilience, and `seedDataLoaded` flag tracking.
- `DataTransferConfiguration` — new Spring `@Configuration` class providing bounded `ThreadPoolTaskExecutor` beans for concurrent HTTP-PUSH (`httpPushTransferExecutor`) and HTTP-PULL (`httpPullTransferExecutor`) transfers; core/max pool size of 8, queue capacity of 50, graceful shutdown on Spring context close.
- `NegotiationConfiguration` — new Spring `@Configuration` class in the negotiation module providing the `negotiationTaskScheduler` bean (`ThreadPoolTaskScheduler`, pool size 5, thread prefix `negotiation-retry-`) for non-blocking retry scheduling in `AutomaticNegotiationService`; pool size tunable via `application.negotiation.scheduler.pool-size`.
- `DataTransferConfigurationTest` and `NegotiationConfigurationTest` — unit tests covering the new scheduler beans.

### Changed
- `downloadData()` endpoint now correctly returns HTTP 400 when the transfer process is not in `STARTED` state, was already downloaded, or a download is already in progress. Previously, the async refactor caused all validation failures to be silently swallowed and always return HTTP 202.
- Resolved 11 bugs identified in a deep-scan audit of `DataTransferAPIService` and related classes:
  - Temporary IAM user leak on `requestTransfer()` failure — `deleteTemporaryUser()` is now always called in a `finally` block.
  - Blocking `.join()` removed from `DataTransferAPIController.downloadData()`; replaced with fire-and-forget `+` `.exceptionally()` logging; controller now always returns HTTP 202 Accepted for the async download path.
  - `terminateTransfer()` — temporary IAM user was not cleaned up on the success path; `deleteTemporaryUser()` now called.
  - Audit event calls used `Map.of()` which throws `NullPointerException` on null `consumerPid`/`providerPid`; replaced with a private `auditMap()` helper that silently skips null entries.
  - `DataTransferAPIController.getTransferProcesses()` — array index out of bounds on `sort[1]` when only one sort field is provided; added length guard.
  - `policyCheck()` — replaced bare `assert` on response with an explicit null check and meaningful `DataTransferAPIException`.
  - State-transition methods (`startTransfer`, `completeTransfer`, `terminateTransfer`, `suspendTransfer`) — added null guard on callback address before sending protocol messages.
  - `startTransfer()` — `findArtifact()` was called unconditionally at method start; moved inside the `ROLE_PROVIDER + HTTP_PULL` block where it is actually needed.
  - `HttpPullTransferStrategy` and `HttpPushTransferStrategy` — blocking `.join()` and `HttpURLConnection` leak fixed using `AtomicReference` + `thenCompose` pattern; connection is now disconnected via `whenComplete` on all paths.
  - `S3AsyncUploadStrategy.uploadParts()` — blocking `.join()` on executor thread replaced with `runAsync` + `thenCompose(allOf(...).thenApply(...))`.
- Applied 7 additional code-quality fixes from the same deep-scan:
  - Corrected `suspendTransfer` Javadoc (incorrectly stated `COMPLETED` instead of `SUSPENDED`).
  - `suspendTransfer` and `terminateTransfer` audit events now publish the post-transition object instead of the stale pre-transition reference.
  - `viewData()` — added `isDownloaded` pre-check; presigned URL is only generated when the process is both `COMPLETED` and downloaded.
  - `viewData()` exception message: added missing separator and null guard on `getLocalizedMessage()`.
  - `DataTransferAPIService` — `ObjectMapper` is now injected as a Spring-managed bean via constructor instead of being instantiated as a field.
  - `S3UploadStrategyFactory.getStrategy()` — added null-check on `uploadMode` property.
  - `S3TransferStrategy` — marked `@Deprecated` with explanatory Javadoc; removed unused `s3ClientService` field.
- `InitialDataLoader` no longer aborts application startup when the seed data JSON file is missing from the classpath; the loader now logs an info message and returns cleanly. Any I/O or parse error during loading is also caught and logged without re-throwing.
- `TemporaryBucketUserService.createTemporaryUser()` — added compensating `deleteUser()` call in a `catch` block to prevent orphaned IAM users when policy attachment or MongoDB persistence fails after the IAM user has already been created.
- `TemporaryBucketUserService.deleteTemporaryUser()` — policy is now revoked before the IAM user is deleted so the user loses access immediately, not after.
- Using temporary user for S3 upload in HTTP-PUSH transfer strategy, with policy scoped to single object key and cleanup after transfer completion.
- S3 multipart upload default chunk size reduced from 50 MB to 10 MB (10,485,760 bytes); updated in `S3Properties`, all `application*.properties` files (ci, connector, terraform), and upload strategy unit tests.
- Default `s3.upload-mode` changed from `ASYNC` to `SYNC` in `application-consumer.properties` and `application-provider.properties`.
- `InitialDataLoader.loadMockData()` now skips S3 upload entirely when no new MongoDB seed documents were inserted (missing file, all duplicates, or Mongo failure); `seedDataLoaded` flag tracks this across the `CommandLineRunner` → `ApplicationReadyEvent` lifecycle.
- `AbstractDataTransferService` constructor extended with `DataTransferProperties`; cascaded to `DataTransferService` and `TCKDataTransferService`. Automatic transfer triggers wired in: Provider fires `AutoTransferStartEvent` after storing `REQUESTED`; Consumer fires `AutoTransferDownloadEvent` after storing `STARTED` (HTTP_PULL only). `retryCount` is now preserved across the `REQUESTED → STARTED` state transition.
- `AbstractDataTransferService` — encrypts the `secretKey` in `DataAddress` endpoint properties before persisting the `REQUESTED` transfer process to MongoDB for HTTP_PUSH transfers; `FieldEncryptionService` injected via constructor.
- `HttpPushTransferStrategy` — decrypts the `secretKey` from `DataAddress` endpoint properties when building the destination S3 config map; `FieldEncryptionService` injected via constructor.
- `HttpPullTransferStrategy` — replaced static `Executors.newFixedThreadPool(8)` and two-constructor workaround with a single `@Autowired` constructor injecting the Spring-managed `httpPullTransferExecutor` bean via `@Qualifier`; ensures graceful shutdown and named threads (`http-pull-transfer-N`) consistent with `HttpPushTransferStrategy`.
- `AsynchronousSpringEventsConfig` — removed `taskScheduler()` bean, `schedulerPoolSize` field, and `@EnableScheduling`; class is now purely event-dispatch infrastructure (`taskExecutor` + `applicationEventMulticaster`).
- `AutomaticNegotiationService` — constructor parameter `TaskScheduler` qualified with `@Qualifier("negotiationTaskScheduler")`; now resolved from `NegotiationConfiguration` instead of `AsynchronousSpringEventsConfig`.
- `AutomaticDataTransferService` — constructor parameter `TaskScheduler` qualified with `@Qualifier("transferTaskScheduler")`; resolved from `DataTransferConfiguration` with thread prefix `transfer-retry-`; pool size tunable via `application.transfer.scheduler.pool-size`.

## [0.6.8-SNAPSHOT] - 23.03.2026.

### Added
- Automatic data transfer across the full happy-path state machine for both Provider and Consumer roles, covering HTTP_PULL and HTTP_PUSH formats.
- New `AutomaticDataTransferService` — encapsulates retry scheduling and `TERMINATED` fallback for all automatic transfer transitions; the retry loop uses `Thread.sleep` on the already-async listener thread so no HTTP thread is blocked during inter-retry delays.
  - `processStart(id)` — retries `apiService.startTransfer(id)` (sends `TransferStartMessage`); for HTTP_PUSH on the Provider side, automatically chains `processDownload(id)` after a successful start so that the artifact is pushed to the Consumer's S3 endpoint without any additional trigger.
  - `processDownload(id)` — retries `apiService.downloadData(id).join()`; `downloadData` already chains `completeTransfer` on success, so no separate COMPLETED trigger is needed.
- New `AutomaticDataTransferListener` — dedicated async `@EventListener` component that delegates each auto-transfer event to `AutomaticDataTransferService`.
- New domain events (Java Records) in `it.eng.datatransfer.event`:
  - `AutoTransferStartEvent` — fired by the Provider after storing `REQUESTED` state; triggers `TransferStartMessage`.
  - `AutoTransferDownloadEvent` — fired by the Consumer after storing `STARTED` state (HTTP_PULL only); triggers data download and auto-completion.
- `retryCount` field added to `TransferProcess` model — persisted to MongoDB (`@JsonIgnore`, internal bookkeeping); preserved across state transitions and application restarts.
- `withRetryCount(int)` helper method on `TransferProcess` — creates a new instance with only the retry counter updated, mirroring the same helper on `ContractNegotiation`.
- New configuration properties for automatic transfer retry behaviour:
  - `application.automatic.transfer=false` — master switch; mirrors `application.automatic.negotiation`.
  - `application.automatic.transfer.retry.max=3` — maximum retry attempts before transitioning to `TERMINATED`.
  - `application.automatic.transfer.retry.delay.ms=2000` — delay in milliseconds between retry attempts.
- Force-terminate fallback: if the graceful `TransferTerminationMessage` also fails, the `TransferProcess` is force-set to `TERMINATED` locally and a `PROTOCOL_TRANSFER_TERMINATED` audit event is published.
- Integration test `AutomaticDataTransferIT` — standalone two-instance Spring Boot test using Testcontainers (shared MongoDB, per-instance MinIO) and WireMock, mirroring the structure of `AutomaticNegotiationIT`:
  - `automaticDataTransfer_httpPull_reachesCompletedOnBothSides` — full HTTP_PULL happy-path; both Consumer and Provider reach `COMPLETED`; artifact verified in Consumer MinIO.
  - `automaticDataTransfer_httpPush_reachesCompletedOnBothSides` — full HTTP_PUSH happy-path; Provider auto-pushes artifact to Consumer MinIO after `TransferStartMessage` is acknowledged; both sides reach `COMPLETED`.
  - `automaticDataTransfer_providerCannotSendStartMessage_bothReachTerminated` — WireMock intercepts `TransferStartMessage` with 500 on all attempts; retry budget exhausted; both Consumer and Provider reach `TERMINATED`.
- Unit tests: `AutomaticDataTransferServiceTest` and `AutomaticDataTransferListenerTest`.

### Changed
- `AbstractDataTransferService` — added `DataTransferProperties` constructor parameter (cascades to `DataTransferService` and `TCKDataTransferService`); added auto-trigger after `initiateDataTransfer` stores `REQUESTED` (Provider — fires `AutoTransferStartEvent`); added auto-trigger after `startDataTransfer` stores `STARTED` (Consumer + HTTP_PULL only — fires `AutoTransferDownloadEvent`; format guard ensures SFTP and HTTP_PUSH are excluded).
- `AutomaticDataTransferService.processStart` — after `startTransfer` succeeds, detects HTTP_PUSH + Provider role and chains `processDownload` automatically (no new events or listener changes required; the push phase shares the same retry budget as the start phase).
- `DataTransferProperties` — added `automaticTransfer`, `maxRetryAttempts`, and `retryDelayMs` fields bound via `@Value`.
- All `application*.properties` files — added `application.automatic.transfer`, `application.automatic.transfer.retry.max`, and `application.automatic.transfer.retry.delay.ms` keys across provider, consumer, TCK, test, CI Docker, and Terraform configurations.

## [0.6.7-SNAPSHOT] - 18.03.2026.

### Added
- Automatic contract negotiation across the full happy-path state machine for both Provider and Consumer roles.
- New `AutomaticNegotiationService` — encapsulates retry scheduling and `TERMINATED` fallback for all automatic transitions; retries are dispatched via `TaskScheduler` so no thread is blocked during the inter-retry delay.
- New `AutomaticNegotiationListener` — dedicated async `@EventListener` component that delegates each auto-negotiation event to `AutomaticNegotiationService`.
- New domain events (Java Records) in `it.eng.negotiation.event`:
  - `AutoNegotiationAgreedEvent` — fired by Provider after storing `REQUESTED` or `ACCEPTED`; triggers `ContractAgreementMessage`.
  - `AutoNegotiationFinalizeEvent` — fired by Provider after storing `VERIFIED`; triggers `ContractNegotiationEventMessage:finalized`.
  - `AutoNegotiationAcceptedEvent` — fired by Consumer after storing `OFFERED` (initial offer only); triggers `ContractNegotiationEventMessage:accepted`.
  - `AutoNegotiationVerifyEvent` — fired by Consumer after storing `AGREED`; triggers `ContractAgreementVerificationMessage`.
- `retryCount` field added to `ContractNegotiation` model — persisted to MongoDB, preserved across state transitions and app restarts.
- `withRetryCount(int)` helper method on `ContractNegotiation` — creates a new instance with only the retry counter updated.
- New configuration properties for automatic negotiation retry behaviour:
  - `application.automatic.negotiation.retry.max=3` — maximum retry attempts before transitioning to `TERMINATED`.
  - `application.automatic.negotiation.retry.delay.ms=2000` — delay in milliseconds between retry attempts.
- Force-terminate fallback: if the graceful `ContractNegotiationTerminationMessage` also fails, the CN is force-set to `TERMINATED` locally and a `PROTOCOL_NEGOTIATION_TERMINATED` audit event is published.
- Integration test `AutomaticNegotiationIT` — two-instance Spring Boot test using Testcontainers (MongoDB, MinIO) and WireMock:
  - `automaticNegotiation_consumerInitiated_reachesFinalizedOnBothSides` — full happy-path, both sides reach `FINALIZED`.
  - `automaticNegotiation_providerUnreachable_consumerReachesTerminated` — WireMock intercepts `ContractAgreementMessage` with 500, proxies termination; both sides reach `TERMINATED`.
  - `automaticNegotiation_consumerUnreachable_providerReachesTerminated` — WireMock intercepts `ContractAgreementVerificationMessage` with 500, proxies termination; both sides reach `TERMINATED`.
- Unit tests: `AutomaticNegotiationServiceTest` and `AutomaticNegotiationListenerTest`.

### Changed
- `AsynchronousSpringEventsConfig` — replaced `SimpleAsyncTaskExecutor` (unbounded, one thread per task) with a bounded `ThreadPoolTaskExecutor` for the event multicaster; added a `ThreadPoolTaskScheduler` bean (`taskScheduler`) for non-blocking retry scheduling in `AutomaticNegotiationService`. Pool sizes are tunable via `application.events.executor.*` and `application.events.scheduler.pool-size` properties.
- `ContractNegotiationProviderService.handleContractRequestMessage` — replaced deprecated `ContractNegotationOfferRequestEvent` with `AutoNegotiationAgreedEvent`; added auto-trigger after `ACCEPTED` and `VERIFIED` states.
- `ContractNegotiationConsumerService.handleContractAgreementMessage` — replaced commented-out TODO block with `AutoNegotiationVerifyEvent`; added auto-trigger after `OFFERED` state.
- `ContractNegotiationProperties` — added `maxRetryAttempts` and `retryDelayMs` fields bound via `@Value`.

### Removed
- Deprecated `ContractNegotationOfferRequestEvent` publish call from `ContractNegotiationProviderService.handleContractRequestMessage`.
- Deprecated `handleContractNegotiationOfferResponse` event listener from `ContractNegotiationListener`.
- Deprecated `handleContractNegotiationOfferResponse` method from `ContractNegotiationEventHandlerService`.
- Deprecated `validateOffer(ContractNegotationOfferRequestEvent)` method from `CatalogService`.

## [0.6.5-SNAPSHOT] - 04.03.2026.

### Security

- Upgraded Spring Boot from `3.1.2` to `3.5.11`, resolving multiple CVEs in Spring Framework and Spring Security:
  - CVE-2023-34053, CVE-2024-38816, CVE-2024-38819, CVE-2025-41242 (Spring WebMVC path traversal / DoS)
  - CVE-2024-22243, CVE-2024-22259, CVE-2024-22262, CVE-2024-38809, CVE-2024-38820 (Spring Web SSRF / open redirect / DoS)
  - CVE-2024-22234, CVE-2024-22257, CVE-2024-38827 (Spring Security broken access control)
  - CVE-2024-38821 (Spring Security static resource authorization bypass)
- Upgraded `tomcat-embed-core` from `10.1.34` to `10.1.50` (BOM override), resolving 13 CVEs including:
  - CVE-2025-24813 (CRITICAL – partial PUT RCE / information disclosure)
  - CVE-2025-48988, CVE-2025-48989 (HIGH – DoS in multipart upload / made-you-reset)
  - CVE-2025-31650, CVE-2025-49125, CVE-2025-66614 and others (MEDIUM/LOW)
- Upgraded `jackson-core`, `jackson-databind`, `jackson-annotations`, `jackson-datatype-jsr310` from `2.17.1` to `2.18.6` (BOM override):
  - GHSA-72hv-8253-57qq (HIGH – async parser number length constraint bypass leading to DoS)
- Upgraded `netty-codec-http`, `netty-codec-http2` and full Netty suite from `4.1.119.Final` to `4.2.8.Final` (BOM override):
  - CVE-2025-58056 (LOW – request smuggling via chunk extension LF parsing)
  - CVE-2025-55163 (HIGH – HTTP/2 MadeYouReset DDoS)
- Upgraded `commons-lang3` from `3.17.0` to `3.18.0` (BOM override):
  - CVE-2025-48924 (MEDIUM – uncontrolled recursion / StackOverflowError DoS)
- Upgraded `org.apache.mina:mina-core` from `2.2.3` to `2.2.4`:
  - CVE-2024-52046 (CRITICAL – deserialization RCE via ObjectSerializationDecoder)
- Upgraded `commons-io:commons-io` from `2.11.0` to `2.14.0`:
  - CVE-2024-47554 (HIGH – XmlStreamReader CPU exhaustion DoS)
- Upgraded `org.apache.httpcomponents.client5:httpclient5` from `5.4.1` to `5.4.3` (BOM override):
  - CVE-2025-27820 (HIGH – PSL validation bug disables domain checks for cookies and host name verification)
- Upgraded `net.minidev:json-smart` from `2.5.1` to `2.5.2` (BOM override):
  - CVE-2024-57699 (HIGH – uncontrolled recursion / stack exhaustion DoS on deeply nested JSON)
- Upgraded `com.nimbusds:nimbus-jose-jwt` from `9.47` to `10.0.2` (BOM override):
  - CVE-2025-53864 (MEDIUM – uncontrolled recursion DoS via deeply nested JSON in JWT claim set)
- Upgraded `io.minio:minio-admin` (and all MinIO artifacts) from `8.5.7` to `8.6.0`:
  - CVE-2025-59952 (HIGH – XML tag value substitution exposes system properties and environment variables)
- Upgraded `org.apache.sshd` suite from `2.11.0` to `2.14.0` (latest stable, resolves vulnerability warnings reported by IntelliJ IDEA)
- Upgraded `org.assertj:assertj-core` from `3.26.3` to `3.27.7` (BOM override):
  - CVE-2026-24400 (HIGH – XXE vulnerability in `isXmlEqualTo`/`XmlStringPrettyFormatter` allows arbitrary file read, SSRF and DoS via untrusted XML input)
- Added spotbugs plugin configuration to parent `pom.xml` with default parameters and suppression file
  
### Changed

- Extracted all hardcoded dependency versions into properties in the parent `pom.xml`
- Moved all third-party dependency version definitions into `<dependencyManagement>` section in parent `pom.xml`
- Added `okhttp.version` property (`4.12.0`) and explicit `dependencyManagement` entry for `com.squareup.okhttp3:okhttp`
- Split testcontainers versioning into two properties:
  - `testcontainers.version=2.0.3` – core artifact (required for Docker Desktop compatibility)
- Added `spring.boot.version`, `tomcat.version`, `jackson.version`, `netty.version`, `commons-lang3.version` properties for BOM override transparency
- Added explicit `value` attribute to all `@PathVariable` annotations across all controllers — required by Spring Framework 6.x which no longer infers parameter names from bytecode without the `-parameters` compiler flag
- Removed unused `org.json:json`, `org.eclipse.parsson:parsson` and `jakarta.json-api` dependencies — no source code imports any of them; the entire codebase uses only Jackson (`com.fasterxml.jackson`) for JSON handling; removing `org.json` also eliminates the duplicate class warning at startup
- Updated release procedure

## [0.6.4-SNAPSHOT] - 24.12.2025.

### Changed

- Enhanced S3 configuration to support both MinIO and AWS S3 endpoints
- S3ClientProvider now handles AWS-specific client creation and caching
- BucketCredentials management adapted for AWS IAM users
- S3BucketProvisionService updated to work with both MinIO and AWS S3

## [0.6.3-SNAPSHOT] - 01.12.2025.

### Added

- Logic for deciding which S3 client to use - synchronous or asynchronous based on s3.upload.mode property 
or ApplicationProperty in Mongo
- New S3UploadStrategy and implementation classes for synchronous and asynchronous upload

### Changed

- Conditional GlobalSSLConfiguration creation based on ssl.enabled property (FTP impact)
- Improved logic for async S3 Multipart upload - now using CompletableFuture.supplyAsync for each part upload
- testcontainers version bumped to 2.0.3 (docker 4.53.0 compliance)

## [0.6.0-SNAPSHOT] - 28.11.2025.

### Added

- Support for new Dataspace Protocol version 2025-1
- New GitHub Action (manually triggered) to run TCK tests against running connector
- Documentation how to run TCK tests using CMD and GitHub Action
- Terraform for deploying connector to Kubernetes cluster locally
- GitHub Action tests for Contract Negotiation with counteroffer flow

### Changed

- Renamed integration test classes to have IT suffix
- Configured maven surefire and failsafe plugins to have different includes for unit and integration tests

## [0.5.6-SNAPSHOT] - 24.11.2025.

### Added

- Support for TLS communication (enabling TLS for OkHttpClient and S3 clients)
- Scripts for generating self-signed certificates for connector
- Documentation for setting up TLS communication between connectors

## [0.5.5-SNAPSHOT] - 31.10.2025.

### Changed

- GitHub Copilot suggestions before release

## [0.5.4-SNAPSHOT] - 24.09.2025.

### Added

- GHA Build update, branches can also have fix/ prefix

### Changed

- Fixed serializers to have correct error message in case of validation error (missing dspace prefix in some cases)
- Serializers now throw ValidationException instead of e.printStackTrace()

## [0.5.3-SNAPSHOT] - 18.09.2025.

### Added

- Logic for static serving /.well-known/dspace-version document
- New properties for DSpace version document; stored in database; logic for retrieving and parsing properties
- New set of GitHub Action that will be used to test Connector related features

## [0.5.2-SNAPSHOT] - 17.09.2025.

### Added

- Added HTTP-Push transfer format
- Added HTTP-Push transfer diagram

### Changed

- Since the consumer won't know when the data will be uploaded, the COMPLETED state will be used as the indicator.
  After successfully finishing the upload, the provider will send a TransferProcessCompleted message.
  The isDownloaded flag will remain in the code for the moment but might be removed in the future.
- Changed HTTP-Pull transfer diagram

## [0.5.1-SNAPSHOT] - 08.08.2025.

### Changed

- Updated release GitHub action to use new versioning scheme

## [0.4.11-SNAPSHOT] - 04.08.2025.

### Added

- Created validateProtocol methods for Catalog model classes
- Added additional checks for Catalog protocol endpoint to ensure that all required properties are set

## [0.4.10-SNAPSHOT] - 29.07.2025.

### Changed

- Added check if bucket already exists, does have proper credentials, and create ones that are missing
- Updated junit tests

## [0.4.9-SNAPSHOT] - 25.07.2025.

### Added

- Added pagination for API endpoints (AuditEvent, ContractNegotiation, TransferProcess)

### Changed

- Refactored default Spring publisher, using AuditEventPublisher instead
- Updated junit tests
- Updated integration tests for pagination
- Postman collection updated with new endpoints and pagination

## [0.4.8-SNAPSHOT] - 16.07.2025.

### Added

- Added new API endpoint to fetch all AuditEventTypes
- Proper handling for GenericFilter timestamp query parameters

## [0.4.7-SNAPSHOT] - 11.07.2025.

### Added

- AuditEvent document and CRUD classes for storing audit events in MongoDB
- Covered Contract Negotiation flow with AuditEvent
- Covered Data Transfer flow with AuditEvent

### Changed

- Added publish AuditEvent for DataTransfer events and PolicyDecision
- GenericDynamicFilterRepository for repositories that require dynamic filtering

## [0.4.6-SNAPSHOT] - 08.08.2025.

### Added

- TransferProcessRepositoryCustom and TransferProcessRepositoryCustomImpl for custom queries for additional filtering
- GenericFilterBuilder for building custom filters directly from request

### Changed

- Updated TransferProcessApiController and TransferProcessService to use TransferProcessRepositoryCustom and additional
  filtering
- Updated tests and add new ones related to new implementation

## [0.4.5-SNAPSHOT] - 04.07.2025.

### Added

- New event and logic for logging DataTransfer events

### Changed

- DataTransferAPIController.downloadData is now async - response with code 202 is returned and download is done in
  background
- Refactored DataTransferStrategy and implementing classes to return CompletableFuture<Void> for transfer method
- GeneratePresignURL uses BucketCredentials
- Renamed DataTranferMockObjectUtil to DataTransferMockObjectUtil
- Updated TransferProcessApiController and TransferProcessService to use TransferProcessRepositoryCustom and additional
  filtering
- Updated tests and Postman collection

## [0.4.4-SNAPSHOT] - 03.07.2025.

### Added

- When creating S3 bucket, a policy for restricting access will be created
- S3 client providers, with caching, for creating clients with different configurations
- IAM user management for S3 bucket access
- New dependency - io.minio:minio-admin:8.5.7 for managing IAM users for MiniIO
- Encrypting secretKey in BucketCredentialsEntity
- Created S3ServerException

### Changed

- MinIO version minio/minio:RELEASE.2025-04-22T22-12-26Z - has extended UI interface
- Move deleteBucket to S3BucketProvisionService
- Updated tests

## [0.4.3-SNAPSHOT] - 20.06.2025.

### Added

- 3 new fields in ApplicationProperty, needed for UI

## [0.4.2-SNAPSHOT] - 19.06.2025.

### Added

- added try-catch block to handle exceptions in DataTransferApiService, when creating DataAddress with presigned URL
- On Catalog request, filter out datasets serving files still uploading

## [0.4.1-SNAPSHOT] - 18.06.2025.

### Changed

- Refactored HttpPullTransferStrategy to use S3ClientService.uploadFile
- S3ClientService.uploadFile now closes stream after upload
- Updated junit tests

## [0.3.2-SNAPSHOT] - 10.06.2025.

### Added

- Support for MinIO as an external storage for artifacts
- New properties for S3 storage configuration:
    - `s3.endpoint=http://localhost:9000`
    - `s3.accessKey=minioadmin`
    - `s3.secretKey=minioadmin`
    - `s3.region=us-east-1`
    - `s3.bucketName=dsp-true-connector-provider`
    - `s3.externalPresignedEndpoint=http://localhost:9000`
- Service for S3 storage operations
- Artifact as files are uploaded into S3 bucket and dataset points to the S3 file
- DataAddress contains S3 presigned URL for download
- Consumer transfer uses chunked download and upload from S3 via presigned URL

### Changed

- MongoDataLoader renamed to InitialDataLoader

### Removed

- Removed old artifact logic, now using S3 for file storage

## [0.1.6-SNAPSHOT] - 24.04.2025.

### Added

- Created and Modifed date fields set to Instant.now on creation

### Changed

- Removed PDF and JSON as distributions and using HTTP Data PULL

## [0.1.5-SNAPSHOT] - 23.04.2025.

### Changed

- Updated documentation, fixed typos and added missing information

## [0.1.4-SNAPSHOT] - 02.04.2025.

### Added

- New policy related classes in Negotiation module (domain, evaluators, service classes; PIP, PDP, PEP, PAP)
- New Location and Purpose service
- Added 2 new constraints: SPATIAL and PURPOSE (for now simple evaluation from property file; should be changed with
  claims)
- 2 new properties for location and purpose

```
application.usagecontrol.constraint.location=EU
application.usagecontrol.constraint.purpose=demo
```

- Added audit fields on ContractNegotiation and TransferProcess

### Changed

- Rewired policy evaluation to newly added logic

### Removed

- Old services and validators for count and dateTime

## [0.1.3-SNAPSHOT] - 28-03-2025

### Changed

- fixed issue when Content-Disposition header is not present in the response

## [0.1.2-SNAPSHOT] - 20-03-2025

### Added

- New GitHub Action script to trigger develop merge and increase version number
- New GitHub Action script for doing release (set release version, create tag, set next develop version, create dev PR)

## [0.1.1] - 14-03-2025

### Changed

- switched from embedded mongodb to dockerized mongodb with test containers for integration tests

## [0.1.1] - 14-03-2025

### Added

- OCSP logic for validating TLS certificate
- OCSP documentation and how to
- TLS properties for connector; default connector setup is http
- New connector-a, connector-b and truststore files

## [0.1.1] - 10-03-2025

### Changed

- separated execution of integration tests (use mvn clean verify
  for [building](https://maven.apache.org/guides/introduction/introduction-to-the-lifecycle.html) and testing)

## [0.1.1] - 03-03-2025

### Added

- Added integration tests for distribution and dataservice API
- Added multiple junit tests for Tools module

## [0.1.1] - 27-02-2025

### Changed

- Updated build sequence, enforce checkstyle on build, fails if checkstyle is not OK
- Updated javadoc to pass checkstyle
- Bumped version of embedded mongodb to 7.0.12 (same as Dockerized)

## [0.1.1] - 26-02-2025

### Added

- ApplicationPropertyChangedEvent and listener

### Changed

- Moved daps properties from property file and using only from Mongo
- Moved protocol.authentication.enabled from property file and using it from Mongo
- Update property expects List of properties
- Postman collection updated

### Removed

- ApplicationProperties endpoint for single property

## [0.1.1] - 21-02-2025

### Changed

- Removed catalog data from test scope initial_data.json
- All IT inserts data before using it/verify logic and does cleanup after test
- Force buffer flush for get external data and transfer file

## [0.1.1] - 19-02-2025

### Added

- Added authorization for external artifact

## [0.1.1] - 10-02-2025

### Added

- Added download and view endpoints to Data Transfer API

## [0.1.1] - 28-01-2025

### Changed

- Deleting the dataset now deletes also the artifact

## [0.1.1] - 27-01-2025

### Changed

- Artifact logic is directly tied to dataset (you can't insert a dataset without an artifact)

## [0.1.1] - 15-01-2025

### Added

- Added delete artifact

## [0.1.1] - 09-01-2025

### Changed

- Rename serializers to match module they belong to (Tools/Catalog/Negotiation/TransferSerializer)
- ToolsSerializer does not use JacksonAnnotationIntrospector
- Moved InstantSerializer and InstantDeserializer to tools module
- Serializer must have following ordering for modules - .addModules(new JavaTimeModule(), instantConverterModule)

## [0.1.1] - 08-01-2025

### Added

- Spring profile for reading initial data

### Changed

- Refactor integration tests, split into separate classes
- Excluded *.json files from target jar archive

## [0.1.1] - 31-12-2024

### Added

- Added external data download

### Changed

- Now using artifact object for storing file and external metadata and using it on data download

## [0.1.1] - 27-12-2024

### Added

- New password strength validation properties
- Logic for reading password validation properties and configuring validator
- Tools Serializer - deserializePlain(String jsonStringPlain, TypeReference<T> typeRef)

## [0.1.1] - 20-12-2024

### Added

- User CRUD endpoints and logic (create user, find, update user and update password)
- Tools module - ExceptionApiAdvice handler
- org.passay:passay:1.6.6 and password strength check library
- GHA API user test cases

## [0.1.1] - 28-11-2024

### Added

- Added API Data Transfer GHA tests

### Changed

- Added role check on Data Transfer start message protocol and API endpoints to prevent consumer from sending start
  message after request message instead of provider

### Removed

- Removed protocol Data Transfer GHA tests

## [0.1.1] - 27-11-2024

### Changed

- Moved integration tests into packages
- ContractNegotiationAPIException accepts ContractNegotiationErrorMessage as parameter
- ContractNegotiationAPIService when error happens, create ContractNegotiationErrorMessage
- Dependency changed from de.flapdoodle.embed.mongo.spring30x to de.flapdoodle.embed.mongo.spring3x
- DataTransferAPIException accepts TransferError as parameter
- DataTransferApiService when error happens, create TransferError (requestTransfer)
- TransferProcess and ContractNegotiation sets correct id when deserialized from plain string

### Added

- Wiremock to simulate provider in integration requests
- DataTransferApi tests

## [0.1.1] - 22-11-2024

### Changed

- ContractNegotiation.callbackAddress on consumer side value set to provider address
- Terminate negotiation API request - based on role, it sends to provider protocol address or consumer callback address

### Added

- Provider handleTermination request

## [0.1.1] - 21-11-2024

### Added

- Added role filter to GET Transport Process API endpoint

### Changed

- Initiate transfer process API endpoint now uses initialized transfer processes
- Download now uses data from DB (not the hardcoded John Doe)

## [0.1.1] - 19-11-2024

### Changed

- Changed proxy requests to be POST instead GET (because of mandatory body)
- GenericApiResponse.timestamp LocalDateTime to ZonedDateTime
- Updated postman collection

## [0.1.1] - 12-11-2024

### Added

- API proxy endpoints to fetch remote catalog and dct:format for dataset

### Changed

- Updated postman collection

## [0.1.1] - 07-11-2024

### Added

- TransferRequest initiate - protocol endpoint check if provided dct:format is supported by negotiated dataset
- OkHttpClient.sendInternalRequest

### Changed

- DataTransferFormat.HttpData-PULL (was before HTTP_PULL)
- GenericApiResponse.timestamp added @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS")
- Serializers added InstantSerializer, InstantDeserializer and JavaTimeModule

## [0.1.1] - 07-11-2024

### Added

- New property *application.usagecontrol.enabled=true*
- Logic for optional usageControl; feature can be turned on or off by setting the property

## [0.1.1] - 06-11-2024

### Changed

- Initiate transfer process protocol endpoint now uses initialized transfer processes

## [0.1.1] - 28-10-2024

### Added

- Added new INITIALIZE state for Transfer Processes
- Added logic for creating Transfer Process in INITIALIZE state
- Added API endpoints to get fileId and dct:format

## [0.1.1] - 24-10-2024

### Added

- Offer validation - check if offer.target == dataset.id

## [0.1.1] - 23-10-2024

### Added

- Upload and list artifacts that will be shared as dataset
- When verifying agreement additional check (policyEnforcement for agreement exists) added
- New CatalogErrorAPIException that translates to HTTP 400 response

## [0.1.1] - 20-10-2024

### Added

- Added logic for DataTransfer API

### Changed

- DataTransfer now checks that the Agreement exists and that it's linked to a FINALIZED Contract Negotiation

## [0.1.1] - 09-10-2024

### Added

- Initial logic for policy enforcement (count and dateTime as left operands)
- PolicyEnforcement model, repo and service classes that holds count for agreement
- PolicyManager - class that gets access count and update counter when artifact will be accessed
- AgreementAPI - enforceAgreement logic
- Event when accessing resource, used to increase count for agreementId

### Changed

- Operator TERM_LTEQ to LTEQ

## [0.1.1] - 04-10-2024

### Added

- New mandatory property application.protocol.authentication.enabled=true
- DataspaceProtocolEndpointsExceptionHandler - returns valid protocol error based on resource accessed
- ProtocolEndpointsAuthenticationFilter - filter that creates dummy authorization if security for protocol endpoints is
  disabled
- DataspaceProtocolEndpointsAuthenticationEntryPoint - custom authentication class to handle Spring Security errors in
  protocol way

## [0.1.0] - 13-09-2024

### Added

- Setup project structure (multimodule maven project:tools, catalog, negotiation, dataTransfer)
- Catalog protocol and API logic implementation (controller, service, model; junit and integration tests)
- Negotiation protocol and API logic implementation (controller, service, model; junit and integration tests) -
  Agreement enforcement is currently checking only if agreement is present, it does not check for constraints
- Data Transfer protocol logic implementation (controller, service, model; junit and integration tests) - REST pull
  implementation without authorization, with hardcoded value/artifact
- Postman collection for testing endpoints
- Configured GitHub actions to run tests

## [0.0.1] - 12-09-2024

### Added

- GHA test for API endpoints
- Distribution - format as reference

### Changed

- DataService is connector
- Plain serializers returns '@id'
- Postman collection updated
- generated identifiers have 'urn:uuid' as prefix (catalog, negotiation and dataTransfer)

### Removed

- removed servesDataset from DataService as per
  protocol (https://docs.internationaldataspaces.org/ids-knowledgebase/v/dataspace-protocol/catalog/catalog.protocol#id-1.1.3-data-service)

## [0.0.1] - 27-08-2024

### Added

- Added role (consumer or provider) to Contract Negotiation
- Added Agreement reference to to Contract Negotiation

### Removed

- Removed consumerPid and providerPid from Offer and Agreement

## [0.0.1] - xx-08-2024

### Added

- Junit tests to cover Catalog module classes java->String->java2 java.equals(java2)

### Changed

- Plain Serializer - JacksonAnnotationIntrospector to skip JsonProperty annotation
- Model classes implements Serializable
- Enum classes JsonCreator - create enum from String (plain and protocol string)
- Builder creates 'id' in "urn:uuid" + UUID.randomUUID() format if 'id' not present
- Collections reverted to Set

## [0.0.1] - 07-08-2024

### Added

- TransferTerminationMessage message provider and consumer callback logic (plus junit and integration tests)
- DataTransferConsumerCallbackTest - integration test class for consumer callback logic
- DataTransferApiTest - integration test for API logic

### Changed

- Agreement service (filter download url) in data transfer module sends request to check if agreement is valid

## [0.0.1] - 06-08-2024

### Added

- TransferSuspensionMessage message provider and consumer callback logic (plus junit and integration tests)
- Added TransferProcessChangeEvent and listener to log transition change
- DataTransferEventListener - placeholder logic for manipulating data transfers (start/stop/suspend)
- DataTransferFormat enum

### Changed

- Updated GitHub action to include suspend message in transfer artifact
- SFTP server starting on event published (TransferStartMessage from TransferRequestMessage.foramt=example:SFTP

## [0.0.1] - 02-08-2024

### Added

- New catalog API exceptions

### Changed

- Catalog API exceptions now wrapped in GenericApiResponse

### Removed

- Status code from GenericApiResponse

## [0.0.1] - 30-07-2024

### Added

- TransferCompletionMessage message provider and consumer callback logic (plus junit and integration tests)
- GitHub action to test request transfer, start, download artifact and send completion message

### Changed

- ROLE_CONNECTOR to fix authorization for protocol endpoints using jwt

## [0.0.1] - 2024-07-24

### Added

- Added CORS configuration

### Changed

- Moved some common service logic to BaseService
- Renamed APIs to be REST compliant

### Removed

- Removed transformers from Negotiation module

## [0.0.1] - 2024-07-22

### Added

- TransferStartMessage logic for provider and consumer callback (controller and service layer)
- DataTransfer API controller, service, junit and integration tests (get TransferProcess, by state and all)
- Negotiation module - API endpoint for agreement check (valid or not)
- AbstractTransferMessage implements Serializable

## Updated

- Code coverage (junit and integration)
- TransferRequestMessage - call to negotiation for agreement validity check before proceeding
- Negotiation module - renamed ModelUtil to MockObjectUtil (aligned with other modules)
- postman collection

## [0.0.1] - 2024-07-12

### Added

- provider endpoint and logic for initiating data transfer
- junit and integration tests
- GHA for data transfer request

### Changed

- updated Postman collection for /transfers/request

## [0.0.1] - 2024-07-10

### Added

- dockerized the application
- added integration tests to GHA

### Changed

- certificate private key password now used from application.properties

## [0.0.1] - 2024-07-09

### Added

- Added API endpoints for accepting and declining negotiation from provider side
- Added API endpoint for finding contract negotiations by state or all

### Changed

- Reviewed negotiation flow
- Updated postman collection

## [0.0.1] - 2024-06-28

### Changed

- updated verified and finalized states in negotiation module
- separated consumer and provider callback addresses in negotiation module

## [0.0.1] - 2024-06-25

### Added

- model, service and repository to manage Application Properties
- API controller to expose services
- Configuration @Component class to insert application.properties entries in Mongodb at startup

### Changed

- Postman collection and enviroment (with new API)
- initial_data.json (adding application_properties)
-

## [0.0.1] - 2024-06-25

### Added

- DataTransfer Consumer callback controller and junit tests

## [0.0.1] - 2024-06-21

### Added

- dataTransfer module, POC for REST pull artifact
- duplicate TransferProcess and ContractNegotiation with new status
- DataService, update method
- DataTransfer exception advice

### Removed
