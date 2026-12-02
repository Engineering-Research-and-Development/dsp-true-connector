package it.eng.connector.dcp;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.participant.ParticipantContextResolver;
import it.eng.dcp.common.participant.PathParticipantContextResolver;
import it.eng.dcp.spi.testkit.ParticipantContextResolverContractTest;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the shared resolver contract against the connector's configured path resolver.
 */
class TenantParticipantContextResolverContractTest extends ParticipantContextResolverContractTest {

    private DcpProperties properties;
    private ParticipantContextResolver participantContextResolver;

    @BeforeEach
    void setUp() {
        properties = new DcpProperties();
        participantContextResolver = new PathParticipantContextResolver(
                properties.basePaths(), properties.getParticipant().getReservedIds());
    }

    @Test
    @DisplayName("the default path resolver reserves the consumer DSP prefix")
    void defaultReservedIdsContainConsumerPrefix() {
        assertThat(properties.getParticipant().getReservedIds()).contains("consumer");
    }

    /**
     * Returns the path resolver built from the DCP base paths and reserved IDs.
     *
     * @return the path resolver
     */
    @Override
    protected ParticipantContextResolver resolver() {
        return participantContextResolver;
    }

    /**
     * Builds a DCP request for the given participant.
     *
     * @param participantId the participant identifier
     * @return the request
     */
    @Override
    protected HttpServletRequest requestFor(String participantId) {
        return new MockHttpServletRequest("GET", "/" + participantId + "/dcp/presentations/query");
    }

    /**
     * Builds an unscoped DCP request.
     *
     * @return the request
     */
    @Override
    protected HttpServletRequest unscopedRequest() {
        return new MockHttpServletRequest("GET", "/dcp/presentations/query");
    }

    /**
     * Returns the first enabled test participant ID.
     *
     * @return the participant ID
     */
    @Override
    protected String participantIdA() {
        return "tenant-a";
    }

    /**
     * Returns the second enabled test participant ID.
     *
     * @return the participant ID
     */
    @Override
    protected String participantIdB() {
        return "tenant-b";
    }

    /**
     * Declares that this resolver supports multiple participants.
     *
     * @return {@code true}
     */
    @Override
    protected boolean supportsMultipleParticipants() {
        return true;
    }

    /**
     * Returns the reserved IDs configured for the connector.
     *
     * @return the reserved IDs
     */
    @Override
    protected Set<String> reservedIds() {
        return properties.getParticipant().getReservedIds();
    }
}
