package it.eng.connector.dcp;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.model.ServiceEntry;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.spi.testkit.ParticipantContextProviderContractTest;
import it.eng.tools.model.Tenant;
import it.eng.tools.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Runs the shared provider contract against the connector tenant registry adapter.
 */
@ExtendWith(MockitoExtension.class)
class TenantParticipantContextProviderContractTest extends ParticipantContextProviderContractTest {

    private static final String BASE_URL = "https://connector.example:8443/";

    @Mock
    private TenantRepository tenantRepository;

    private TenantParticipantContextProvider tenantProvider;

    @BeforeEach
    void setUp() {
        lenient().when(tenantRepository.findById("tenant-a"))
                .thenReturn(Optional.of(tenant("tenant-a", true)));
        lenient().when(tenantRepository.findById("tenant-b"))
                .thenReturn(Optional.of(tenant("tenant-b", true)));
        lenient().when(tenantRepository.findById("tenant-disabled"))
                .thenReturn(Optional.of(tenant("tenant-disabled", false)));

        DidDocumentConfig didDocumentConfig = DidDocumentConfig.builder()
                .did("did:web:connector.example%3A8443")
                .baseUrl(BASE_URL)
                .protocol("https")
                .host("connector.example")
                .port("8443")
                .keystorePath("dcp-signing.p12")
                .keystoreAlias("dcp-signing")
                .serviceEntries(List.of(DidDocumentConfig.ServiceEntryConfig.builder()
                        .id("credential-service")
                        .type("CredentialService")
                        .endpointPath("/dcp")
                        .build(),
                        DidDocumentConfig.ServiceEntryConfig.builder()
                                .id("issuer-service-base")
                                .type("IssuerService")
                                .endpointPath("")
                                .build(),
                        DidDocumentConfig.ServiceEntryConfig.builder()
                                .id("external-issuer-service")
                                .type("IssuerService")
                                .issuerLocation("https://issuer.example/metadata")
                                .build()))
                .build();
        DcpProperties properties = new DcpProperties();
        properties.getTrustedIssuers().put(
                "MembershipCredential", "did:web:issuer-one, did:web:issuer-two, ");
        properties.getIssuer().setLocation("https://issuer.example");
        tenantProvider = new TenantParticipantContextProvider(
                tenantRepository, properties, didDocumentConfig);
    }

    @Test
    @DisplayName("tenant contexts derive unique DIDs, service URLs, and signing-key aliases")
    void tenantContextDerivesTenantDidAndServiceEndpoint() {
        ParticipantContext context = tenantProvider.findEnabled("tenant-a").orElseThrow();
        ParticipantContext secondContext = tenantProvider.findEnabled("tenant-b").orElseThrow();

        assertThat(context.did()).isEqualTo("did:web:connector.example%3A8443:tenant-a");
        assertThat(context.serviceEntries()).containsExactly(
                new ServiceEntry("credential-service", "CredentialService",
                        "https://connector.example:8443/tenant-a/dcp"),
                new ServiceEntry("issuer-service-base", "IssuerService",
                        "https://connector.example:8443/tenant-a"),
                new ServiceEntry("external-issuer-service", "IssuerService",
                        "https://issuer.example/metadata"));
        assertThat(context.signingKey().keystorePath()).isEqualTo("dcp-signing.p12");
        assertThat(context.signingKey().alias()).isEqualTo("dcp-signing-74656e616e742d61");
        assertThat(context.signingKey().alias()).isNotEqualTo(secondContext.signingKey().alias());
        assertThat(context.trustedIssuers()).containsEntry("MembershipCredential",
                List.of("did:web:issuer-one", "did:web:issuer-two"));
        assertThat(context.issuerMetadata().issuerLocation()).isEqualTo("https://issuer.example");
    }

    @Test
    @DisplayName("each lookup reflects the current tenant registry state")
    void lookupReadsTenantRegistryEveryTime() {
        when(tenantRepository.findById("tenant-a"))
                .thenReturn(Optional.of(tenant("tenant-a", true)))
                .thenReturn(Optional.of(tenant("tenant-a", false)));

        assertThat(tenantProvider.findEnabled("tenant-a")).isPresent();
        assertThat(tenantProvider.findEnabled("tenant-a")).isEmpty();
        verify(tenantRepository, times(2)).findById("tenant-a");
    }

    /**
     * Returns the connector tenant provider under test.
     *
     * @return the provider
     */
    @Override
    protected ParticipantContextProvider provider() {
        return tenantProvider;
    }

    /**
     * Returns the first enabled participant fixture.
     *
     * @return the first participant
     */
    @Override
    protected ParticipantContext participantA() {
        return tenantProvider.find("tenant-a").orElseThrow();
    }

    /**
     * Returns the second enabled participant fixture.
     *
     * @return the second participant
     */
    @Override
    protected ParticipantContext participantB() {
        return tenantProvider.find("tenant-b").orElseThrow();
    }

    /**
     * Declares that the adapter supports multiple tenants.
     *
     * @return {@code true}
     */
    @Override
    protected boolean supportsMultipleParticipants() {
        return true;
    }

    /**
     * Returns the disabled tenant fixture ID.
     *
     * @return the disabled tenant ID
     */
    @Override
    protected Optional<String> disabledParticipantId() {
        return Optional.of("tenant-disabled");
    }

    private static Tenant tenant(String id, boolean enabled) {
        return Tenant.Builder.newInstance()
                .id(id)
                .name(id)
                .participantId("urn:connector:" + id)
                .enabled(enabled)
                .build();
    }
}
