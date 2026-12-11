package it.eng.connector.dcp;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.model.ServiceEntry;
import it.eng.dcp.common.participant.IssuerMetadataConfiguration;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import it.eng.dcp.common.util.DidUrlConverter;
import it.eng.tools.model.Tenant;
import it.eng.tools.repository.TenantRepository;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Resolves DCP participant contexts from the connector tenant registry.
 */
public class TenantParticipantContextProvider implements ParticipantContextProvider {

    private final TenantRepository tenantRepository;
    private final DcpProperties dcpProperties;
    private final DidDocumentConfig didDocumentConfig;

    /**
     * Creates the provider from the connector tenant registry and DCP configuration.
     *
     * @param tenantRepository the tenant registry
     * @param dcpProperties the shared DCP configuration
     * @param didDocumentConfig the DCP DID document configuration
     */
    public TenantParticipantContextProvider(TenantRepository tenantRepository,
                                            DcpProperties dcpProperties,
                                            DidDocumentConfig didDocumentConfig) {
        this.tenantRepository = tenantRepository;
        this.dcpProperties = dcpProperties;
        this.didDocumentConfig = didDocumentConfig;
    }

    /**
     * Finds a tenant and builds its participant context using a fresh registry lookup.
     *
     * @param participantContextId the tenant identifier
     * @return the participant context, or empty when no tenant has that ID
     */
    @Override
    public Optional<ParticipantContext> find(String participantContextId) {
        return tenantRepository.findById(participantContextId).map(this::toParticipantContext);
    }

    private ParticipantContext toParticipantContext(Tenant tenant) {
        String baseUrl = didDocumentConfig.getEffectiveBaseUrl();
        String did = tenantDid(didDocumentConfig, tenant.getId());
        List<ServiceEntry> serviceEntries = didDocumentConfig.getServiceEntries().stream()
                .map(entry -> new ServiceEntry(entry.getId(), entry.getType(),
                        serviceEndpoint(baseUrl, tenant.getId(), entry)))
                .toList();
        Map<String, List<String>> trustedIssuers = new LinkedHashMap<>();
        dcpProperties.getTrustedIssuers().forEach((credentialType, issuerDids) ->
                trustedIssuers.put(credentialType, Arrays.stream(issuerDids.split(","))
                        .map(String::trim)
                        .filter(StringUtils::hasText)
                        .toList()));
        String issuerLocation = dcpProperties.getIssuer() == null
                ? null : dcpProperties.getIssuer().getLocation();

        return new ParticipantContext(
                tenant.getId(),
                did,
                new SigningKeyReference(didDocumentConfig.getKeystorePath(),
                        tenantKeyAlias(didDocumentConfig.getKeystoreAlias(), tenant.getId())),
                serviceEntries,
                trustedIssuers,
                new IssuerMetadataConfiguration(issuerLocation),
                tenant.isEnabled() ? ParticipantState.ENABLED : ParticipantState.DISABLED);
    }

    /**
     * Builds the DID of a tenant from the configured DID document base URL.
     *
     * @param didDocumentConfig the DCP DID document configuration
     * @param tenantId the tenant identifier
     * @return the tenant DID, {@code did:web:<host>:<tenantId>}
     */
    public static String tenantDid(DidDocumentConfig didDocumentConfig, String tenantId) {
        return DidUrlConverter.convertUrlToDid(didDocumentConfig.getEffectiveBaseUrl()) + ":" + tenantId;
    }

    static String tenantKeyAlias(String aliasPrefix, String tenantId) {
        return aliasPrefix + "-" + HexFormat.of().formatHex(tenantId.getBytes(StandardCharsets.UTF_8));
    }

    private static String serviceEndpoint(String baseUrl,
                                          String tenantId,
                                          DidDocumentConfig.ServiceEntryConfig entry) {
        if (StringUtils.hasText(entry.getIssuerLocation())) {
            return entry.getIssuerLocation();
        }
        String tenantBaseUrl = baseUrl.replaceAll("/+$", "") + "/" + tenantId;
        String endpointPath = entry.getEndpointPath();
        if (!StringUtils.hasText(endpointPath)) {
            return tenantBaseUrl;
        }
        return tenantBaseUrl + "/" + endpointPath.replaceAll("^/+", "");
    }
}
