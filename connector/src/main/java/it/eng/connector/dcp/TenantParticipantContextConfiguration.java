package it.eng.connector.dcp;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.participant.ParticipantAdminAuthorization;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantContextResolver;
import it.eng.dcp.common.participant.ParticipantKeyProvider;
import it.eng.dcp.common.participant.PathParticipantContextResolver;
import it.eng.dcp.common.security.DcpAuthorities;
import it.eng.dcp.common.security.DcpEndpointGroups;
import it.eng.dcp.common.service.KeyMetadataService;
import it.eng.dcp.common.service.KeyService;
import it.eng.tools.repository.TenantRepository;
import it.eng.tools.service.TenantParticipantIdPolicy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Registers the connector tenant adapter when DCP uses path-based participant resolution.
 */
@Configuration
@ConditionalOnClass(name = "it.eng.dcp.common.participant.ParticipantContextProvider")
@ConditionalOnProperty(name = "dcp.participant.resolver", havingValue = "path")
@Conditional(DcpModuleEnabledCondition.class)
public class TenantParticipantContextConfiguration {

    /**
     * Creates the tenant-backed participant provider.
     *
     * @param tenantRepository the connector tenant registry
     * @param dcpProperties the shared DCP configuration
     * @param didDocumentConfig the DCP DID document configuration
     * @return the tenant participant provider
     */
    @Bean
    public ParticipantContextProvider tenantParticipantContextProvider(TenantRepository tenantRepository,
                                                                       DcpProperties dcpProperties,
                                                                       DidDocumentConfig didDocumentConfig) {
        return new TenantParticipantContextProvider(tenantRepository, dcpProperties, didDocumentConfig);
    }

    /**
     * Creates a tenant-scoped key provider for path-resolved connector participants.
     *
     * @param keyService key loading and rotation service
     * @param keyMetadataService participant-scoped key lifecycle metadata
     * @param didDocumentConfig the connector DCP keystore configuration
     * @param dcpProperties DCP grace-period configuration
     * @return the tenant key provider
     */
    @Bean
     @ConditionalOnMissingBean(ParticipantKeyProvider.class)
    public ParticipantKeyProvider tenantParticipantKeyProvider(KeyService keyService,
                                                               KeyMetadataService keyMetadataService,
                                                               DidDocumentConfig didDocumentConfig,
                                                               DcpProperties dcpProperties) {
        return new TenantParticipantKeyProvider(keyService, keyMetadataService, didDocumentConfig, dcpProperties);
    }

    /**
     * Creates the tenant-aware resolver for DCP routes and Holder administration requests.
     *
     * @param dcpProperties the DCP base paths and reserved participant IDs
     * @return the tenant-aware participant resolver
     */
    @Bean
    public ParticipantContextResolver tenantParticipantContextResolver(DcpProperties dcpProperties) {
        Set<String> reservedIds = new LinkedHashSet<>(dcpProperties.getParticipant().getReservedIds());
        PathParticipantContextResolver pathResolver =
                new PathParticipantContextResolver(dcpProperties.basePaths(), reservedIds);
        List<String> holderAdministrationPaths = DcpEndpointGroups.from(dcpProperties)
                .administrationEndpoints().stream()
                .filter(endpoint -> DcpAuthorities.DCP_HOLDER_ADMIN.equals(endpoint.authority()))
                .map(DcpEndpointGroups.AdministrationEndpoint::pathPattern)
                .toList();
        return new TenantParticipantContextResolver(pathResolver, holderAdministrationPaths);
    }

    /**
     * Creates the connector tenant-bound administration authorization hook.
     *
     * @return the tenant administration authorization
     */
    @Bean
    public ParticipantAdminAuthorization tenantParticipantAdminAuthorization() {
        return new TenantParticipantAdminAuthorization();
    }

    /**
     * Creates the filter that scopes connector tenant context to DCP requests.
     *
     * @param resolver the DCP request participant resolver
     * @param provider the tenant participant provider
     * @return the participant context filter
     */
    @Bean
    public TenantParticipantContextFilter tenantParticipantContextFilter(ParticipantContextResolver resolver,
                                                                         ParticipantContextProvider provider) {
        return new TenantParticipantContextFilter(resolver, provider);
    }

    /**
     * Creates the policy requiring a tenant participant ID to equal the tenant DID.
     *
     * @param didDocumentConfig the DCP DID document configuration
     * @return the tenant participant ID policy
     */
    @Bean
    public TenantParticipantIdPolicy tenantDidParticipantIdPolicy(DidDocumentConfig didDocumentConfig) {
        return tenantId -> Optional.of(TenantParticipantContextProvider.tenantDid(didDocumentConfig, tenantId));
    }

    /**
     * Creates the startup check that warns about enabled tenants whose participant ID is not their DID.
     *
     * @param tenantRepository the connector tenant registry
     * @param policy the tenant participant ID policy
     * @return the startup check
     */
    @Bean
    public TenantParticipantIdMismatchReporter tenantParticipantIdMismatchReporter(
            TenantRepository tenantRepository, TenantParticipantIdPolicy policy) {
        return new TenantParticipantIdMismatchReporter(tenantRepository, policy);
    }
}
