package it.eng.connector.dcp;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.config.ParticipantContextConfiguration;
import it.eng.dcp.common.participant.ContextParticipantKeyProvider;
import it.eng.dcp.common.participant.ParticipantAdminAuthorization;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantContextResolver;
import it.eng.dcp.common.participant.ParticipantKeyProvider;
import it.eng.dcp.common.service.KeyMetadataService;
import it.eng.dcp.common.service.KeyService;
import it.eng.tools.repository.TenantRepository;
import it.eng.tools.service.TenantContextHolder;
import it.eng.tools.service.TenantParticipantIdPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Tests conditional registration of the connector DCP participant adapter.
 */
class TenantParticipantContextConfigurationTest {

    @Configuration
    @EnableConfigurationProperties(DcpProperties.class)
    static class DcpPropertiesConfiguration {
    }

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TenantParticipantContextConfiguration.class, DcpPropertiesConfiguration.class)
            .withBean(TenantRepository.class, () -> mock(TenantRepository.class))
            .withBean(DidDocumentConfig.class, this::didDocumentConfig)
            .withBean(KeyService.class, () -> mock(KeyService.class))
            .withBean(KeyMetadataService.class, () -> mock(KeyMetadataService.class));

    @Test
    @DisplayName("path mode registers tenant participant adapter beans by default")
    void pathModeRegistersAdapterByDefault() {
        contextRunner.withPropertyValues("dcp.participant.resolver=path")
                .run(context -> {
                    assertThat(context).hasSingleBean(ParticipantContextProvider.class);
                    assertThat(context).hasSingleBean(ParticipantAdminAuthorization.class);
                    assertThat(context).hasSingleBean(TenantParticipantContextFilter.class);
                    assertThat(context).doesNotHaveBean(ParticipantKeyProvider.class);
                });
    }

    @Test
    @DisplayName("path mode replaces the single-participant DCP defaults")
    void pathModeReplacesDcpDefaults() {
        contextRunnerWithDcpDefaults()
                .withPropertyValues("dcp.participant.resolver=path")
                .run(context -> {
                    assertThat(context.getBean(ParticipantContextProvider.class))
                            .isInstanceOf(TenantParticipantContextProvider.class);
                    assertThat(context.getBean(ParticipantAdminAuthorization.class))
                            .isInstanceOf(TenantParticipantAdminAuthorization.class);
                    assertThat(context.getBean(ParticipantKeyProvider.class))
                            .isInstanceOf(ContextParticipantKeyProvider.class);
                    assertThat(context.getBean(ParticipantContextResolver.class))
                            .isInstanceOf(TenantParticipantContextResolver.class);
                });
    }

    @Test
    @DisplayName("a Holder administration request resolves the authenticated tenant")
    void holderAdministrationRequestResolvesAuthenticatedTenant() {
        contextRunner.withPropertyValues("dcp.participant.resolver=path")
                .run(context -> {
                    TenantContextHolder.setTenantId("tenant-a");
                    try {
                        assertThat(context.getBean(ParticipantContextResolver.class)
                                .resolve(new MockHttpServletRequest("GET", "/api/v1/dcp/issuer-metadata")))
                                .contains("tenant-a");
                        assertThat(context.getBean(ParticipantContextResolver.class)
                                .resolve(new MockHttpServletRequest("GET", "/api/did")))
                                .contains("tenant-a");
                    } finally {
                        TenantContextHolder.clear();
                    }
                });
    }

    @Test
    @DisplayName("path mode registers a policy expecting the tenant DID, fixed mode does not")
    void participantIdPolicyIsRegisteredOnlyInPathMode() {
        contextRunner.withPropertyValues("dcp.participant.resolver=path")
                .run(context -> assertThat(context.getBean(TenantParticipantIdPolicy.class)
                        .expectedParticipantId("tenant-a"))
                        .contains("did:web:connector.example:tenant-a"));
        contextRunner.withPropertyValues("dcp.participant.resolver=fixed")
                .run(context -> assertThat(context).doesNotHaveBean(TenantParticipantIdPolicy.class));
    }

    @Test
    @DisplayName("fixed mode does not register tenant participant adapter beans")
    void fixedModeDoesNotRegisterAdapter() {
        contextRunner.withPropertyValues("dcp.participant.resolver=fixed")
                .run(context -> assertThat(context).doesNotHaveBean(ParticipantContextProvider.class));
    }

    @Test
    @DisplayName("an absent resolver setting leaves the adapter unregistered")
    void defaultResolverDoesNotRegisterAdapter() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(ParticipantContextProvider.class));
    }

    @Test
    @DisplayName("adapter remains active when either DCP module is enabled")
    void adapterIsActiveWhenEitherDcpModuleIsEnabled() {
        contextRunner.withPropertyValues(
                        "dcp.participant.resolver=path",
                        "dcp.holder.enabled=false",
                        "dcp.verifier.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(ParticipantContextProvider.class));
    }

    @Test
    @DisplayName("disabled Holder and Verifier modules do not register the adapter")
    void disabledDcpModulesDoNotRegisterAdapter() {
        contextRunner.withPropertyValues(
                        "dcp.participant.resolver=path",
                        "dcp.holder.enabled=false",
                        "dcp.verifier.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ParticipantContextProvider.class));
    }

    private DidDocumentConfig didDocumentConfig() {
        return DidDocumentConfig.builder()
                .did("did:web:connector.example")
                .baseUrl("https://connector.example")
                .host("connector.example")
                .port("443")
                .keystorePath("dcp-signing.p12")
                .keystoreAlias("dcp-signing")
                .serviceEntries(List.of(DidDocumentConfig.ServiceEntryConfig.builder()
                        .id("credential-service")
                        .type("CredentialService")
                        .endpointPath("/dcp")
                        .build()))
                .build();
    }

    private ApplicationContextRunner contextRunnerWithDcpDefaults() {
        return contextRunner.withUserConfiguration(ParticipantContextConfiguration.class);
    }
}
