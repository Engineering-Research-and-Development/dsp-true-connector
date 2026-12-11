package it.eng.dcp.common.security;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.security.DcpEndpointGroups.AdministrationEndpoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DcpEndpointGroupsTest {

    @Test
    @DisplayName("The groups follow the default base paths")
    void from_defaultProperties_usesDefaultBasePaths() {
        DcpEndpointGroups groups = DcpEndpointGroups.from(new DcpProperties());

        assertEquals(List.of("/dcp/**", "/*/dcp/**", "/issuer/**", "/*/issuer/**"), groups.protocolPaths());
        assertEquals(List.of("/.well-known/did.json", "/issuer/status/**", "/*/issuer/status/**"), groups.publicPaths());
    }

    @Test
    @DisplayName("The groups follow configured base paths, ignoring surrounding slashes")
    void of_customBasePaths_computesPaths() {
        DcpEndpointGroups groups = DcpEndpointGroups.of("/credential-service/", "issuance");

        assertEquals(List.of("/credential-service/**", "/*/credential-service/**", "/issuance/**", "/*/issuance/**"),
                groups.protocolPaths());
        assertTrue(groups.publicPaths().contains("/issuance/status/**"));
        assertTrue(groups.publicPaths().contains("/*/issuance/status/**"));
    }

    @Test
    @DisplayName("Each administration endpoint names the authority that protects it")
    void administrationEndpoints_nameTheirAuthority() {
        DcpEndpointGroups groups = DcpEndpointGroups.of("dcp", "issuer");

        assertTrue(groups.administrationEndpoints().contains(
                new AdministrationEndpoint("/api/issuer/**", DcpAuthorities.DCP_ISSUER_ADMIN)));
        assertTrue(groups.administrationEndpoints().contains(
                new AdministrationEndpoint("/api/key/**", DcpAuthorities.DCP_HOLDER_ADMIN)));
        assertTrue(groups.administrationEndpoints().contains(
                new AdministrationEndpoint("/api/dev/token/**", DcpAuthorities.DCP_HOLDER_ADMIN)));
        assertEquals(groups.administrationEndpoints().size(), groups.administrationPaths().size());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "/", "//"})
    @DisplayName("A blank base path is rejected")
    void of_blankBasePath_throws(String basePath) {
        assertThrows(RuntimeException.class, () -> DcpEndpointGroups.of(basePath, "issuer"));
        assertThrows(RuntimeException.class, () -> DcpEndpointGroups.of("dcp", basePath));
    }

    @Test
    @DisplayName("The groups cannot be changed after construction")
    void groups_areImmutable() {
        DcpEndpointGroups groups = DcpEndpointGroups.of("dcp", "issuer");

        assertThrows(UnsupportedOperationException.class, () -> groups.protocolPaths().add("/x/**"));
        assertThrows(UnsupportedOperationException.class, () -> groups.publicPaths().add("/x/**"));
        assertThrows(UnsupportedOperationException.class, () -> groups.administrationEndpoints().clear());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/.well-known/did.json", "/did.json", "/issuer/did.json", "/a/b/c/did.json"})
    @DisplayName("A path ending in /did.json is a DID document path")
    void isDidDocumentPath_didJson_true(String path) {
        assertTrue(DcpEndpointGroups.isDidDocumentPath(path));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"/issuer/did.json.bak", "/issuer/notdid.json", "/actuator/env/did.json", "/issuer/metadata"})
    @DisplayName("Other paths, and actuator paths, are not DID document paths")
    void isDidDocumentPath_otherPath_false(String path) {
        assertFalse(DcpEndpointGroups.isDidDocumentPath(path));
    }
}
