# Authentication Provider Architecture Diagrams

## System Architecture Overview

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                          Application Startup                                 │
└─────────────────────────────────────────────────────────────────────────────┘
                                      │
                                      ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│  AuthenticationModeResolver                                                  │
│                                                                              │
│  Reads: application.auth.provider = KEYCLOAK | INTERNAL | DISABLED          │
│         application.auth.dcp.enabled = true | false                         │
│                                                                              │
│  Validates:                                                                  │
│    ✓ DISABLED + dcp.enabled=true → startup error                            │
│    ✓ Missing property → defaults to KEYCLOAK                                │
└─────────────────────────────────────────────────────────────────────────────┘
                                      │
                                      ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│  ConnectorSecurityConfig — Six Ordered SecurityFilterChain Beans            │
│                                                                              │
│  @Order(0)  Internal chain /internal/**  (loopback calls, ROLE_INTERNAL)     │
│             In-memory-key token; permitAll() when DISABLED                  │
│                                                                              │
│  @Order(1)  Public chain   explicit allow-list                              │
│                                                                              │
│  @Order(2)  Admin chain    /api/** /actuator/** /env                         │
│             UI provider; DCP admin authorities map to ADMIN/SUPER_ADMIN     │
│                                                                              │
│  @Order(3)  DSP chain      DSP protocol paths                                │
│             DCP when application.auth.dcp.enabled=true, else provider      │
│                                                                              │
│  @Order(4)  DCP chain      /dcp/** /issuer/** and participant-prefixed forms│
│             DCP Self-Issued ID Token; independent of DSP DCP switch          │
│                                                                              │
│  @Order(5)  Default chain  unmatched paths → denyAll()                      │
└─────────────────────────────────────────────────────────────────────────────┘
                                      │
                          ┌───────────┴────────────┬───────────────┐
                          ▼                        ▼               ▼
          ┌───────────────────────┐  ┌──────────────────┐  ┌────────────────┐
          │ KEYCLOAK mode         │  │ INTERNAL mode     │  │ DISABLED mode  │
          │ ─────────────         │  │ ─────────────     │  │ ─────────────  │
          │ KeycloakAuthFilter    │  │ UI / protocol JWT │  │ permitAll()    │
          │ JWT validation        │  │ kind per chain    │  │ matched zones  │
          │ Realm role converter  │  │ role checks       │  │                │
          └───────────────────────┘  └──────────────────┘  └────────────────┘
```

---

## Package Structure

```
tools/src/main/java/it/eng/tools/auth/
│
├── 📦 [Root Package]
│   ├── AuthenticationMode.java                (enum: KEYCLOAK, INTERNAL, DISABLED)
│   ├── AuthenticationModeResolver.java        (resolves provider + dcp.enabled)
│   ├── M2mTokenCache.java                     (outbound token cache, keyed per client and endpoint)
│   └── M2mTokenUnavailableException.java      (outbound token could not be obtained)
│
├── 📦 condition/
│   ├── KeycloakAuthenticationModeCondition.java
│   ├── InternalAuthenticationModeCondition.java
│   └── InternalOrDisabledAuthenticationModeCondition.java
│
├── 📦 internal/
│   ├── InternalCallTokenIssuer.java           (token for loopback calls, in-memory key)
│   └── InternalCallClaims.java                (claim names and constants)
│
└── 📦 keycloak/
    ├── KeycloakAuthenticationService.java     (client-credentials token from the platform discovery document)
    └── KeycloakAuthenticationProperties.java  (@ConfigurationProperties, application.keycloak.backend.*)

connector/src/main/java/it/eng/connector/configuration/
│
├── ConnectorSecurityConfig.java               (unified security config)
├── KeycloakAuthenticationFilter.java          (JWT Bearer validation)
├── KeycloakRealmRoleConverter.java            (realm_access.roles → authorities)
└── DataspaceProtocolEndpointsAuthenticationEntryPoint.java

dcp/dcp-common/src/main/java/it/eng/dcp/common/security/   (DCP protocol authentication component)
│
├── DcpAuthenticationFilter.java               (Bearer Self-Issued ID Token → participant → AuthenticationManager; 401 otherwise)
├── DcpAuthenticationProvider.java             (verifies via DcpCallerVerifier; never falls through)
├── DcpCallerVerifier.java                     (SPI implemented by dcp-verifier's VerifierServiceCallerVerifier)
├── DcpBearerToken.java                        (unauthenticated request: token + routed participant)
├── DcpCallerAuthentication.java               (authenticated: DcpCaller principal, ROLE_CONNECTOR)
└── DcpCaller.java                             (verified caller DID, participant context, access token claims, scopes)
```

---

## Property Resolution Flow

```
┌───────────────────────────────────────────────────────────────┐
│  1. Application Startup                                        │
└───────────────────────────────────────────────────────────────┘
                          │
                          ▼
┌───────────────────────────────────────────────────────────────┐
│  2. AuthenticationModeResolver                                │
│                                                                │
│     Read: application.auth.provider                           │
│                                                                │
│           ├─ "KEYCLOAK" ──────────────────► KEYCLOAK          │
│           ├─ "INTERNAL" ──────────────────► INTERNAL          │
│           ├─ "DISABLED" ──────────────────► DISABLED          │
│           └─ not set   ───────────────────► KEYCLOAK (default)│
│                                                                │
│     Read: application.auth.dcp.enabled                        │
│           ├─ true + DISABLED ─────────────► startup error     │
│           ├─ true  ────────────────────────► dcpEnabled=true  │
│           └─ false / not set ──────────────► dcpEnabled=false │
└───────────────────────────────────────────────────────────────┘
                          │
                          ▼
┌───────────────────────────────────────────────────────────────┐
│  3. Conditional Bean Creation                                 │
│                                                                │
│     @Conditional(KeycloakAuthenticationModeCondition)         │
│       → KeycloakAuthenticationFilter                          │
│       → KeycloakRealmRoleConverter                            │
│       → TrustedIssuerRegistry + issuer-selecting JwtDecoder   │
│       → KeycloakAuthenticationService (+ M2mTokenCache)       │
│                                                                │
│     @Conditional(InternalAuthenticationModeCondition)         │
│       → JwtService (UI and protocol JWTs)                     │
│       → InternalJwtAuthenticationFilter per chain             │
│                                                                │
│     @Conditional(InternalOrDisabledAuthenticationModeCondition)│
│       → UserService  (UserDetailsService, MongoDB-backed)     │
│       → UserApiController  (/api/v1/users active)             │
│                                                                │
│     @Conditional(DcpEnabledCondition)                         │
│       → selects DCP for the DSP chain only                    │
│     DCP chain uses library groups independently               │
└───────────────────────────────────────────────────────────────┘
                          │
                          ▼
┌───────────────────────────────────────────────────────────────┐
│  4. ConnectorSecurityConfig builds filter chains              │
│     and application is ready                                  │
└───────────────────────────────────────────────────────────────┘
```

---

## Security Filter Chain Architecture

```
                    ConnectorSecurityConfig
                    ┌───────────────────────────────────────────┐
                    │  Six SecurityFilterChain beans            │
                    │                                           │
                    │  @Order(0) internalFilterChain            │
                    │    matcher: /internal/**                  │
                    │    auth:    internal-call token           │
                    │             loopback peer only, all modes │
                    │                                           │
                    │  @Order(1) publicFilterChain              │
                    │    matcher: public allow-list              │
                    │                                           │
                    │  @Order(2) adminFilterChain               │
                    │    matcher: /api/** /actuator/** /env      │
                    │    auth:    UI provider, never DCP         │
                    │                                           │
                    │  @Order(3) protocolFilterChain            │
                    │    matcher: /{tenantId}/connector/** ...   │
                    │             /{tenantId}/catalog/**         │
                    │             /{tenantId}/negotiations/**    │
                    │             /{tenantId}/transfers/**       │
                    │    auth:    DCP (if dcp.enabled=true)     │
                    │             replaces auth.provider        │
                    │                                           │
                    │  @Order(4) dcpProtocolFilterChain         │
                    │    matcher: DCP EndpointGroups            │
                    │    auth:    DCP Self-Issued ID Token       │
                    │                                           │
                    │  @Order(5) defaultFilterChain             │
                    │    matcher: unmatched paths                │
                    │    auth:    denyAll()                      │
                    └───────────────────────────────────────────┘
                                        │
              ┌─────────────────────────┼─────────────────────────┐
              ▼                         ▼                         ▼
┌─────────────────────┐   ┌──────────────────────┐   ┌─────────────────────┐
│ KEYCLOAK mode       │   │ INTERNAL mode         │   │ DISABLED mode       │
│ ─────────────────── │   │ ──────────────────    │   │ ─────────────────── │
│ UI issuers on admin │   │ UI JWT on admin       │   │ matched chains      │
│ platform on DSP     │   │ protocol JWT on DSP   │   │ permitAll()         │
│ DCP on DCP (+ DSP   │   │ DCP on DCP (+ DSP     │   │ unmatched denyAll() │
│   when enabled)     │   │   when enabled)       │   │                     │
│                     │   │                       │   │                     │
│ wrong-zone tokens   │   │ wrong-kind JWTs       │   │                     │
│ return 401          │   │ return 401            │   │                     │
└─────────────────────┘   └──────────────────────┘   └─────────────────────┘
```

---

## Request Flow — KEYCLOAK Mode

```
┌─────────────────────────────────────────────────────────────────┐
│                    Incoming HTTP Request                         │
│               Authorization: Bearer <jwt>                       │
└─────────────────────────────────────────────────────────────────┘
                               │
                               ▼
               ┌───────────────────────────────┐
               │ 1. CORS Filter                │
               │    Check origin, add headers  │
               └───────────────────────────────┘
                               │
                               ▼
               ┌───────────────────────────────┐
               │ 2. Security Headers Filter    │
               │    X-Content-Type-Options     │
               │    X-XSS-Protection, HSTS     │
               └───────────────────────────────┘
                               │
                               ▼
               ┌───────────────────────────────┐
               │ 3. KeycloakAuthFilter         │
               │    Extract Bearer token       │
               │    Registry selects issuer    │
               │    from unverified iss, then  │
               │    decode + validate sig/exp  │
               │    Protocol chain: platform   │
               │    only (aud, azp, CONNECTOR) │
               │    Admin chain: tenant and    │
               │    connector-admin only;      │
               │    platform is DSP-only       │
               │    (per-issuer aud/azp/role/  │
               │    tenant_id rules; a role of │
               │    another realm: 401 + audit)│
               └───────────────────────────────┘
                               │
                               ▼
               ┌───────────────────────────────┐
               │ 4. KeycloakRealmRoleConverter │
               │    Extract realm_access.roles │
               │    Allow-list per issuer type │
               │    Tenant: ROLE_ADMIN         │
               │    connector-admin:           │
               │      ROLE_SUPER_ADMIN         │
               │    Platform: ROLE_CONNECTOR   │
               │    only on DSP protocol       │
               │    other roles are dropped    │
               └───────────────────────────────┘
                               │
                               ▼
               ┌───────────────────────────────┐
               │ 4b. ApiTenantContextFilter    │
               │    (/api/**, both modes)      │
               │    tenant = tenant_id claim   │
               │    X-Tenant-Id: super-admin   │
               │    only (400 unknown/disabled,│
               │    403 any other principal)   │
               └───────────────────────────────┘
                               │
                               ▼
               ┌───────────────────────────────┐
               │ 5. Authorization Check        │
               │    /api/**      → ROLE_ADMIN  │
               │    /connector/**→ROLE_CONNECTOR│
               │    /catalog/**  → ROLE_CONNECTOR│
               └───────────────────────────────┘
                              │
               ┌──────────────┴──────────────┐
               ▼ Authorized                  ▼ Unauthorized
┌─────────────────────────┐   ┌──────────────────────────────┐
│ Controller Method       │   │ AuthenticationEntryPoint     │
│ Handle request          │   │ → DataspaceProtocol          │
│ Return response         │   │   ExceptionHandler           │
└─────────────────────────┘   │ → DSP-format 401 JSON body   │
                              └──────────────────────────────┘
```

---

## Request Flow — INTERNAL Mode

```
┌─────────────────────────────────────────────────────────────────┐
│                    Incoming HTTP Request                         │
│                 Authorization: Bearer <JWT>                     │
└─────────────────────────────────────────────────────────────────┘
                               │
                               ▼
               ┌───────────────────────────────┐
               │ 1. CORS / Security Headers    │
               └───────────────────────────────┘
                               │
                               ▼
               ┌───────────────────────────────┐
               │ 2. InternalJwtAuthentication │
               │    Filter in the matched zone │
               │    Verify HS256 signature and │
               │    expiry; reject refresh JWT │
               │    Admin accepts UI JWT       │
               │    DSP accepts protocol JWT   │
               └───────────────────────────────┘
                               │
                               ▼
               ┌───────────────────────────────┐
               │ 3. Authorization Check        │
               │    /api/**      → admin roles │
               │    DSP protocol → CONNECTOR   │
               │    DCP protocol → DCP endpoint│
               │                     validation│
               └───────────────────────────────┘
                               │
               ┌──────────────┴──────────────┐
               ▼ Authorized                  ▼ Unauthorized
┌─────────────────────────┐   ┌──────────────────────────────┐
│ Controller Method       │   │ AuthenticationEntryPoint     │
└─────────────────────────┘   │ → 401 for a wrong token kind │
                               └──────────────────────────────┘
```

---

## Authentication Matrix

| `auth.provider` | `dcp.enabled` | Admin / UI | DSP protocol¹ | DCP protocol² | Public / unmatched |
|---|---:|---|---|---|---|
| `KEYCLOAK` | `false` | Tenant / connector-admin UI JWT | Platform JWT | DCP endpoint token validation | Public allow-list / deny |
| `KEYCLOAK` | `true` | Tenant / connector-admin UI JWT | DCP Self-Issued ID Token | DCP endpoint token validation | Public allow-list / deny |
| `INTERNAL` | `false` | UI JWT | Protocol JWT | DCP endpoint token validation | Public allow-list / deny |
| `INTERNAL` | `true` | UI JWT | DCP Self-Issued ID Token | DCP endpoint token validation | Public allow-list / deny |
| `DISABLED` | `false` | `permitAll()` | `permitAll()` | DCP endpoint token validation | Public allow-list / deny |
| `DISABLED` | `true` | Startup error | Startup error | Startup error | — |

DSP endpoints: `/connector/**`, `/catalog/**`, `/negotiations/**`, `/transfers/**` and tenant-prefixed forms.

DCP endpoints: configured DCP and Issuer base paths, with and without a participant prefix. The DCP authentication switch only selects authentication for the DSP zone.

---

## Deployment Scenarios

### Scenario 1: Keycloak Authentication

```
┌─────────────────────────────────────────────────────────────┐
│                     Docker Compose / Kubernetes             │
├─────────────────────────────────────────────────────────────┤
│                                                              │
│  ┌──────────────────────┐       ┌──────────────────────┐   │
│  │  Keycloak            │       │  DSP Connector       │   │
│  │  Port: 8180          │◄──────┤  Port: 8080          │   │
│  │  Realms:             │  JWT  │                      │   │
│  │   platform           │ Tokens│  application.        │   │
│  │   connector-admin    │       │  auth.provider=      │   │
│  │   tenant-<name>      │       │  KEYCLOAK            │   │
│  │                      │       │                      │   │
│  │  Tenant admin        │       │  keycloak.base-url=  │   │
│  │    → ROLE_ADMIN      │       │  http://keycloak:8180│   │
│  │  platform client     │       │  (issuer registry)   │   │
│  │    → ROLE_CONNECTOR  │       └──────────────────────┘   │
│  └──────────────────────┘                                   │
│                                                              │
│  Flow: User → Keycloak Login → JWT Token → Connector API   │
│                                                              │
└─────────────────────────────────────────────────────────────┘
```

Instead of one fixed issuer, the connector keeps a trusted-issuer registry:

```
Bearer token ──► read unverified iss (selects only, never fetched)
                      │
                      ▼
        ┌───────────────────────────────────────────────┐
        │ TrustedIssuerRegistry                         │
        │  static : <base-url>/realms/platform          │
        │           <base-url>/realms/connector-admin   │
        │  dynamic: <base-url>/realms/<tenant.realm>    │
        │           (enabled tenants, looked up on      │
        │            every request, no cache)           │
        └───────────────────────────────────────────────┘
          unknown issuer ──► 401, no network request
                      │ known
                      ▼
        per-issuer cached decoder (loaded on first use):
          GET <issuer>/.well-known/openid-configuration
          GET jwks_uri  (cached 5 min, refetch on unknown kid)
          verify signature, exp, nbf, exact iss
```

Each chain accepts a different set of issuers (see [security.md](../security.md#trusted-issuers)):

| Chain | Trusted issuers | Extra checks |
|-------|-----------------|--------------|
| Protocol (`/connector/**`, `/catalog/**`, `/negotiations/**`, `/transfers/**`) | `platform` only | `aud`, `azp` equals `application.keycloak.platform-client-id`, realm role `CONNECTOR`; anything else, including tenant and super-admin tokens, gets 401 |
| Admin (`/api/**`, `/actuator/**`, `/env`) | tenant realms and `connector-admin` | Platform issuer is not trusted on admin routes; a platform token gets 401 |
| Internal (`/internal/**`) | none from Keycloak | Internal-call token signed with an in-memory key, `ROLE_INTERNAL`, loopback peer |

Rules the admin chain applies per issuer type; the `platform` rule applies only to DSP protocol routes:

```
                       aud        azp                 allowed role   tenant_id
 tenant realm        ─ audience ─ ui-client-id ────── ADMIN        ─ required, = tenant of the realm
 connector-admin     ─ audience ─ ui-client-id ────── SUPER_ADMIN  ─ absent
 platform            ─ audience ─ platform-client-id─ CONNECTOR    ─ absent

 privileged role of ANOTHER realm in the token ─► 401 + SECURITY_REALM_ROLE_VIOLATION audit
 (role names alone are never trusted; the issuing realm decides)
```

Tenant context and delegation (`ApiTenantContextFilter`, `/api/**`, both modes):

```
 token tenant_id ───────────────► tenant context (tenant users)
 super-admin, no X-Tenant-Id ───► no tenant (cross-tenant view)
 super-admin + X-Tenant-Id ─────► enabled tenant: delegated, TENANT_DELEGATION audit
                                  unknown/disabled tenant: 400
 any other principal + X-Tenant-Id ► 403
```

Users (`KEYCLOAK` mode): the connector has no user API (`/api/v1/users/**` answers 404 for a
super-admin). Super-admins live in `connector-admin`, tenant users in their tenant's realm with a
`tenant_id` equal to the tenant `_id`; both are managed in Keycloak.

See [D-ARC-006](../decisions/architecture/D-ARC-006-per-realm-role-allow-list-and-per-tenant-realm-credentials.md).

The UI signs in to Keycloak directly (authorization code + PKCE) and logs out through Keycloak. The
connector only validates the resulting tokens: in `KEYCLOAK` mode it has no login, refresh, logout
or password-change route (see [security.md](../security.md#getting-tokens)).

### Scenario 2: Internal Authentication

```
┌─────────────────────────────────────────────────────────────┐
│                     Docker Compose / Kubernetes             │
├─────────────────────────────────────────────────────────────┤
│                                                              │
│  ┌──────────────────────┐       ┌──────────────────────┐   │
│  │  MongoDB             │       │  DSP Connector       │   │
│  │  Port: 27017         │◄──────┤  Port: 8080          │   │
│  │  users collection    │ Login │                      │   │
│  │  email/password/roles│ check │  application.        │   │
│  │                      │       │  auth.provider=      │   │
│  │                      │       │  INTERNAL            │   │
│  └──────────────────────┘       │  /api/v1/auth/login  │   │
│                                 │  issues JWT pair     │   │
│                                 └──────────────────────┘   │
│                                                              │
│  Flow: User → email/password login → MongoDB check →         │
│        UI JWT → admin API; protocol JWT → DSP peer           │
│                                                              │
└─────────────────────────────────────────────────────────────┘
```

### Scenario 3: Two Connectors with Keycloak

```
┌─────────────────────────────────────────────────────────────────┐
│                     Production Environment                       │
├─────────────────────────────────────────────────────────────────┤
│                                                                  │
│  ┌──────────────────────────────────────────┐                   │
│  │  Keycloak  (Port: 8180)                  │                   │
│  │  Realm: platform                         │                   │
│  │  Client: dsp-connector-backend           │                   │
│  │  (tenant realms and connector-admin      │                   │
│  │   serve the UI and are not used here)    │                   │
│  └──────────┬──────────────────────┬────────┘                   │
│             │ client credentials   │ client credentials         │
│             │ token (CONNECTOR)    │ token (CONNECTOR)          │
│             ▼                      ▼                            │
│  ┌─────────────────────┐  ┌─────────────────────┐              │
│  │  Consumer Connector │  │  Provider Connector │              │
│  │  Port: 8080         │  │  Port: 8090         │              │
│  │                     │  │                     │              │
│  │  auth.provider=     │  │  auth.provider=     │              │
│  │  KEYCLOAK           │  │  KEYCLOAK           │              │
│  │                     │  │                     │              │
│  │                     │  │                     │              │
│  └──────────┬──────────┘  └─────────────────────┘              │
│             │                       ▲                           │
│             │  DSP Protocol         │                           │
│             │  (Bearer token from   │                           │
│             │   client credentials) │                           │
│             └───────────────────────┘                           │
│                                                                  │
└─────────────────────────────────────────────────────────────────┘
```

Each connector requests its token from the token endpoint in the discovery document of the `platform`
realm, caches it until 30 seconds before it expires, and sends it as the Bearer token. The receiving
connector accepts it only when `aud`, `azp` and the `CONNECTOR` role match (see
[security.md](../security.md#protocol-trust-in-keycloak-mode)). If the token request fails, the protocol
call is not sent (see [security.md](../security.md#outbound-connector-to-connector-token)).

### Scenario 4: Loopback calls on `/internal`

```
┌────────────────────────────── one connector JVM ────────────────────────────┐
│                                                                              │
│  negotiation / data-transfer service                                         │
│    InternalCallTokenIssuer: new token per call                               │
│      HMAC-SHA256, key from SecureRandom at startup, memory only              │
│      sub=internal-call  roles=[ROLE_INTERNAL]  tenant_id  exp=+60 s          │
│        │                                                                     │
│        │  HTTP to localhost, Authorization: Bearer <internal-call token>     │
│        ▼                                                                     │
│  @Order(0) internal chain  /internal/**                                      │
│    verify signature, iss, exp (5 s skew)      → 401 if not an internal token │
│    require ROLE_INTERNAL                      → 403 if missing               │
│    require loopback TCP peer (not X-Forwarded-For) → 403 otherwise           │
│    tenant context from the token's tenant_id (X-Tenant-Id is never read)     │
│        │                                                                     │
│        ▼                                                                     │
│  /internal/v1/offers/validate  /internal/v1/agreements/{id}/enforce          │
│  /internal/v1/datasets/{id}/formats  /internal/v1/datasets/{id}/artifact     │
└──────────────────────────────────────────────────────────────────────────────┘
```

The zone works the same in `INTERNAL` and `KEYCLOAK` mode and needs no configuration. See
[D-ARC-005](../decisions/architecture/D-ARC-005-internal-call-zone-with-in-memory-key.md).

### Scenario 5: Outbound protocol token in `INTERNAL` mode

```
┌─ connector A ──────────────────────────┐          ┌─ connector B ─────────────────────────┐
│ CredentialUtils.getConnectorCredentials│          │ INTERNAL protocol chain               │
│   M2mTokenCache slot "connector-m2m"   │          │   InternalJwtAuthenticationFilter     │
│     miss → InternalProtocolTokenIssuer │          │     verify HS256 with its own         │
│       JwtService.issueProtocolToken()  │          │     application.security.jwt.secret   │
│       HS256, application.security.     │  HTTP    │     (must equal A's)                  │
│       jwt.secret                       │ ───────▶ │   require ROLE_CONNECTOR              │
│       sub=connector                    │ Bearer   │     → 401 invalid, 403 other role     │
│       realm_access.roles=[CONNECTOR]   │          │   principal name = email, or sub      │
│       iat exp jti (no email, no tenant)│ ◀─────── │                                       │
│   no login, no user lookup             │ 401: A   │                                       │
│                                        │ evicts   │                                       │
│                                        │ the slot │                                       │
│                                        │ and      │                                       │
│                                        │ retries  │                                       │
│                                        │ once     │                                       │
└────────────────────────────────────────┘          └───────────────────────────────────────┘
```

The token is not tied to a user, so no seeded connector account is needed. It differs from the
internal-call token of Scenario 4 in key, authority, audience and caching; see
[security.md](../security.md#protocol-token-vs-internal-call-token).

---

---

## Configuration Reference

```properties
# Required — KEYCLOAK | INTERNAL | DISABLED  (default: KEYCLOAK)
application.auth.provider=KEYCLOAK

# Optional DCP override for DSP protocol endpoints
# Cannot be combined with DISABLED.
# application.auth.dcp.enabled=false
```

### KEYCLOAK Mode

```properties
application.auth.provider=KEYCLOAK

application.keycloak.base-url=http://localhost:8180
application.keycloak.audience=dsp-true-connector
application.keycloak.platform-realm=platform
application.keycloak.admin-realm=connector-admin

# Only accepted on protocol routes: the azp of the platform token
application.keycloak.platform-client-id=dsp-connector-backend

# The azp of tenant and connector-admin tokens (the UI's public client)
application.keycloak.ui-client-id=keycloak-api

# Outbound client (platform realm); the token endpoint comes from the realm's discovery document
application.keycloak.backend.client-id=dsp-connector-backend
application.keycloak.backend.client-secret=dsp-connector-backend-secret
application.keycloak.backend.token-caching=true
```

The connector exposes no user API in this mode (`/api/v1/users/**` answers 404); users are created and changed in Keycloak.

### INTERNAL Mode

```properties
application.auth.provider=INTERNAL
```

Users are stored in MongoDB and seeded from `initial_data.json` on startup. `POST /api/v1/auth/login`
issues a UI JWT pair; connector-to-connector DSP calls use a distinct protocol JWT.

### DISABLED Mode

```properties
application.auth.provider=DISABLED
```

Matched endpoints are open — `permitAll()`; unmatched paths are denied. **Do not use in production.**

---

## What Changed from Previous Architecture

### Removed

| Removed | Reason |
|---------|--------|
| `WebSecurityConfig` | Replaced by `ConnectorSecurityConfig` |
| `KeycloakSecurityConfig` | Replaced by `ConnectorSecurityConfig` |
| `DapsAuthenticationService` | DAPS authentication removed |
| `DapsAuthenticationProperties` | DAPS authentication removed |
| `DapsCertificateProvider` | DAPS authentication removed |
| `JwtAuthenticationFilter` | Replaced by `KeycloakAuthenticationFilter` |
| `JwtAuthenticationProvider` | Replaced by `KeycloakAuthenticationFilter` |
| `JwtAuthenticationToken` | Replaced by Spring's `JwtAuthenticationToken` |
| `DataspaceProtocolEndpointsAuthenticationFilter` | Replaced by filter chain URL matching |
| `LegacyAuthenticationModeCondition` | LEGACY mode removed |
| `NonKeycloakAuthenticationModeCondition` | Replaced by `InternalOrDisabledAuthenticationModeCondition` |
| DAPS SSL bundle properties | No longer needed |

### Added

| Added | Description |
|-------|-------------|
| `ConnectorSecurityConfig` | Unified config with 6 ordered `SecurityFilterChain` beans (internal, public, admin, DSP, DCP, deny-by-default) |
| `AuthenticationMode.INTERNAL` | Self-issued UI JWTs and connector protocol JWTs signed with the configured INTERNAL secret |
| `InternalAuthenticationModeCondition` | Enables INTERNAL-only authentication components |
| `InternalOrDisabledAuthenticationModeCondition` | Enables components used by INTERNAL and DISABLED modes |
| `DcpEnabledCondition` | Condition: active when `application.auth.dcp.enabled=true` |
| `DcpEndpointGroups` (`dcp-common`) | Publishes DCP protocol, administration and public endpoint groups |
| `DcpAuthenticationFilter` (`dcp-common`) | Authenticates the DSP zone when `application.auth.dcp.enabled=true`; DCP protocol endpoints validate tokens in their role-specific controllers |

---

*For full authentication documentation see [doc/security.md](../security.md) and
[KEYCLOAK_INTEGRATION_COMPLETE_SUMMARY.md](../../KEYCLOAK_INTEGRATION_COMPLETE_SUMMARY.md).*
