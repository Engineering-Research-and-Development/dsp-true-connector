# DCP SPI Test Kit — User Guide

How to use the `dcp-spi-testkit` module to verify that your implementation of the DCP participant context SPI keeps
participants apart. Reference: [`dcp/dcp-spi-testkit/README.md`](../dcp-spi-testkit/README.md) and
[D-ARC-007](../../doc/decisions/architecture/D-ARC-007-dcp-participant-context.md).

## What it is

`dcp-spi-testkit` publishes **abstract JUnit 5 contract test classes** for the SPI in
`it.eng.dcp.common.participant` (`dcp-common`). You subclass a contract, supply your implementation through a few
fixture methods, and the inherited `@Test` methods run in your own test suite.

The kit is in-process. It complements, and does not replace, the DSP and DCP TCKs, which test the wire protocol.

| Contract class | SPI under test |
|---|---|
| `ParticipantContextProviderContractTest` | `ParticipantContextProvider` |
| `ParticipantContextResolverContractTest` | `ParticipantContextResolver` |
| `ParticipantKeyProviderContractTest` | `ParticipantKeyProvider` |

## 1. Add the dependency

```xml
<dependency>
    <groupId>it.eng</groupId>
    <artifactId>dcp-spi-testkit</artifactId>
    <version>${revision}</version>
    <scope>test</scope>
</dependency>
```

JUnit 5 API, AssertJ and `spring-test` come in transitively.

## 2. Subclass a contract

Rules:

- Implement the abstract fixture methods and add no tests of your own to the subclass.
- Examples below are multi-participant; for a single-participant host see section 5.
- JUnit creates one instance per test: build fixtures in `@BeforeEach`, never in static state.
- Name the class `*Test.java` so Surefire picks it up.

### SPI at a glance

| SPI | Methods the contract exercises |
|---|---|
| `ParticipantContextProvider` | `Optional<ParticipantContext> find(String id)` (any state, empty for unknown); `findEnabled(id)` is a default method that filters out disabled participants. |
| `ParticipantContextResolver` | `Optional<String> resolve(HttpServletRequest)`: the participant ID the request addresses, or empty. |
| `ParticipantKeyProvider` | `ECKey activeSigningKey(ParticipantContext)`, `List<PublishedKey> publishedKeys(ParticipantContext)` (active key first), `String rotate(ParticipantContext)`; all throw `IllegalArgumentException` for a participant the provider does not serve. |

`ParticipantContext` is a record `(id, did, signingKey, serviceEntries, trustedIssuers, issuerMetadata, state)`;
`id`, `did`, `signingKey` and `state` are mandatory. `state` is `ParticipantState.ENABLED` or `DISABLED`.

### Provider (multi-participant)

`ParticipantContextProvider` has a single abstract method, so a map-backed fixture is a lambda.

```java
class TenantParticipantContextProviderContractTest extends ParticipantContextProviderContractTest {

    private static final String DISABLED_ID = "tenant-disabled";

    private final Map<String, ParticipantContext> participants = new HashMap<>();
    private final ParticipantContextProvider provider = id -> Optional.ofNullable(participants.get(id));

    @BeforeEach
    void setUp() {
        add("tenant-a", ParticipantState.ENABLED);
        add("tenant-b", ParticipantState.ENABLED);
        add(DISABLED_ID, ParticipantState.DISABLED);
    }

    @Override protected ParticipantContextProvider provider() { return provider; }
    @Override protected ParticipantContext participantA() { return participants.get("tenant-a"); }
    @Override protected ParticipantContext participantB() { return participants.get("tenant-b"); }
    @Override protected boolean supportsMultipleParticipants() { return true; }
    @Override protected Optional<String> disabledParticipantId() { return Optional.of(DISABLED_ID); }

    private void add(String id, ParticipantState state) {
        participants.put(id, new ParticipantContext(id, "did:web:example.com:" + id,
                new SigningKeyReference(id + ".p12", id + "-key"), List.of(), Map.of(), null, state));
    }
}
```

Use your real tenant-backed provider instead of the map; each participant needs a **distinct DID**.

### Resolver (multi-participant)

Shown with `PathParticipantContextResolver` (`/<participantContextId>/<basePath>/...`); substitute your own resolver.

```java
class TenantResolverContractTest extends ParticipantContextResolverContractTest {

    private static final String BASE_PATH = "dcp";
    private static final Set<String> BASE_PATHS = Set.of(BASE_PATH, "issuer");

    private final Set<String> reservedIds = new DcpProperties().getParticipant().getReservedIds();
    private final ParticipantContextResolver resolver = new PathParticipantContextResolver(BASE_PATHS, reservedIds);

    @Override protected ParticipantContextResolver resolver() { return resolver; }
    @Override protected HttpServletRequest requestFor(String participantId) {
        return new MockHttpServletRequest("POST", "/" + participantId + "/" + BASE_PATH + "/presentations/query");
    }
    @Override protected HttpServletRequest unscopedRequest() {
        return new MockHttpServletRequest("POST", "/" + BASE_PATH + "/presentations/query");
    }
    @Override protected String participantIdA() { return "tenant-a"; }
    @Override protected String participantIdB() { return "tenant-b"; }
    @Override protected boolean supportsMultipleParticipants() { return true; }

    @Override protected Set<String> reservedIds() { // add your base paths and zone prefixes to the defaults
        Set<String> all = new HashSet<>(reservedIds);
        all.addAll(BASE_PATHS);
        return all;
    }
}
```

### Key provider (multi-participant)

Each participant needs its **own key pair and scoped key metadata**, created fresh per test. An implementation may
use separate keystores or unique aliases in a shared keystore; the contract checks key isolation, not storage layout.
The reference test routes each participant to its own `DefaultParticipantKeyProvider` built by `DefaultKeyProviderFixture`
(`dcp/dcp-spi-testkit/src/test/java/it/eng/dcp/spi/testkit/defaults/`):

```java
class TenantKeyProviderContractTest extends ParticipantKeyProviderContractTest {

    @TempDir
    Path keystoreDirectory;

    private DefaultKeyProviderFixture fixtureA;
    private DefaultKeyProviderFixture fixtureB;
    private ParticipantKeyProvider keyProvider;

    @BeforeEach
    void setUp() throws Exception {
        fixtureA = DefaultKeyProviderFixture.create("tenant-a", "did:web:example.com:tenant-a", keystoreDirectory);
        fixtureB = DefaultKeyProviderFixture.create("tenant-b", "did:web:example.com:tenant-b", keystoreDirectory);
        Map<String, ParticipantKeyProvider> byParticipant = Map.of(
                fixtureA.participant().id(), fixtureA.keyProvider(),
                fixtureB.participant().id(), fixtureB.keyProvider());
        keyProvider = new ParticipantKeyProvider() {
            @Override public ECKey activeSigningKey(ParticipantContext p) {
                return byParticipant.get(p.id()).activeSigningKey(p);
            }
            @Override public List<PublishedKey> publishedKeys(ParticipantContext p) {
                return byParticipant.get(p.id()).publishedKeys(p);
            }
            @Override public String rotate(ParticipantContext p) {
                return byParticipant.get(p.id()).rotate(p);
            }
        };
    }

    @Override protected ParticipantKeyProvider keyProvider() { return keyProvider; }
    @Override protected ParticipantContext participantA() { return fixtureA.participant(); }
    @Override protected ParticipantContext participantB() { return fixtureB.participant(); }
    @Override protected boolean supportsMultipleParticipants() { return true; }
    @Override protected void expireKeyGracePeriod() { // no sleeping: age every retired key past its grace period
        fixtureA.expireGracePeriod();
        fixtureB.expireGracePeriod();
    }
}
```

`DefaultKeyProviderFixture` is a test helper of the kit and is not published; in your host build an equivalent
(participant-specific key pairs plus in-memory key metadata) or use your own key store.

## Multi-participant checklist

- `supportsMultipleParticipants()` returns `true` and the B fixtures return a really different participant
  (different ID, DID and key set); otherwise the isolation cases are skipped.
- Provider: three participants, one of them `DISABLED`.
- Resolver: an unscoped request must resolve to empty, never to a default participant.
- Keys: rotating A must not change B's published keys.

## 3. Fixture reference

| Contract | Abstract fixtures | Optional overrides |
|---|---|---|
| Provider | `provider()`, `participantA()`, `participantB()`, `supportsMultipleParticipants()`, `disabledParticipantId()` (`Optional.empty()` if disabled participants cannot be represented) | `unknownParticipantId()` |
| Resolver | `resolver()`, `requestFor(id)`, `unscopedRequest()`, `participantIdA()`, `participantIdB()`, `supportsMultipleParticipants()` | `reservedIds()` (default `internal`, `api`, `actuator`, `.well-known`) |
| Key provider | `keyProvider()`, `participantA()`, `participantB()`, `supportsMultipleParticipants()`, `expireKeyGracePeriod()` | — |

## 4. What gets checked

- **Provider**: unknown ID returns empty; a disabled participant is reported `DISABLED` and `findEnabled` never
  returns it; each context has exactly one DID and a signing key reference; DIDs are unique across participants.
- **Resolver**: an unscoped request never resolves to an arbitrary participant in multi-participant mode; reserved
  IDs are never resolved; resolution is deterministic; a request addressed to a participant resolves to it.
- **Key provider**: the active key signs and the published key verifies; after rotation the previous public key stays
  published (inactive) during the grace period and is removed afterwards; keys are never shared between participants
  and rotating one participant leaves the other's keys untouched. Keys must be ES256 / P-256 (secp256r1).

## 5. Single-participant implementations

Return `false` from `supportsMultipleParticipants()` and `Optional.empty()` from `disabledParticipantId()`. The
multi-participant and disabled-participant cases are then skipped via JUnit assumptions, so they show as *skipped*,
not failed. `participantB()` / `participantIdB()` may throw `UnsupportedOperationException`.

```java
class SingleProviderContractTest extends ParticipantContextProviderContractTest {

    private SingleParticipantContextProvider provider;

    @BeforeEach
    void setUp() {
        DidDocumentConfig config = DidDocumentConfig.builder().did("did:web:example.com:default")
                .baseUrl("https://example.com").keystorePath("eckey.p12").keystoreAlias("default-key")
                .serviceEntries(List.of()).build();
        provider = new SingleParticipantContextProvider(new DcpProperties(), config);
    }

    @Override protected ParticipantContextProvider provider() { return provider; }
    @Override protected ParticipantContext participantA() {
        return provider.find(ParticipantContext.DEFAULT_ID).orElseThrow();
    }
    @Override protected ParticipantContext participantB() {
        throw new UnsupportedOperationException("Single participant");
    }
    @Override protected boolean supportsMultipleParticipants() { return false; }
    @Override protected Optional<String> disabledParticipantId() { return Optional.empty(); }
}
```

## 6. Run

```bash
# the kit's own tests (contracts run against the dcp-common defaults)
mvn -pl dcp/dcp-spi-testkit -am test

# your host module
mvn -pl <your-module> -am -Dtest=*ContractTest test
```

Reference implementations to copy from:
`dcp/dcp-spi-testkit/src/test/java/it/eng/dcp/spi/testkit/defaults/`
(`MultiParticipantContextProviderContractTest`, `PathParticipantContextResolverContractTest`,
`MultiParticipantKeyProviderContractTest`, `DefaultKeyProviderFixture`).

## Troubleshooting

| Symptom | Likely cause |
|---|---|
| Key provider contract fails after the first test | Key storage is shared between tests; recreate it in `@BeforeEach`. |
| "Previous key still published" after `expireKeyGracePeriod()` | The method does not move the clock/retirement timestamps past the grace period of *every* retired key. |
| Resolver contract fails on reserved IDs | Add your own zone prefixes and DCP base paths to `reservedIds()` and make the resolver reject them. |
| Signature verification fails | Keys are not P-256; the contract uses ES256. |
