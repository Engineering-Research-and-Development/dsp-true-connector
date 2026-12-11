package it.eng.dcp.common.rest;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.model.DidDocument;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantNotFoundException;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.RequestParticipantContext;
import it.eng.dcp.common.participant.SigningKeyReference;
import it.eng.dcp.common.service.did.DidDocumentService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GenericDidDocumentControllerTest {

    private static final ParticipantContext DEFAULT_PARTICIPANT =
            participant("default", "did:web:example.com");
    private static final ParticipantContext TENANT_PARTICIPANT =
            participant("tenant-a", "did:web:example.com:tenant-a");
    private static final ParticipantContext FIXED_PATH_PARTICIPANT =
            participant("default", "did:web:example.com:tenant-a");
    private static final DidDocument DEFAULT_DID_DOCUMENT =
            DidDocument.Builder.newInstance().id(DEFAULT_PARTICIPANT.did()).build();
    private static final DidDocument DID_DOCUMENT =
            DidDocument.Builder.newInstance().id(TENANT_PARTICIPANT.did()).build();

    @Mock
    private DidDocumentService didDocumentService;

    @Mock
    private RequestMappingHandlerMapping handlerMapping;

    @Mock
    private ParticipantContextProvider participantContextProvider;

    @Mock
    private RequestParticipantContext requestParticipantContext;

    private DcpProperties dcpProperties;
    private GenericDidDocumentController controller;

    @BeforeEach
    void setUp() {
        dcpProperties = new DcpProperties();
        controller = new GenericDidDocumentController(didDocumentService, dcpProperties, handlerMapping,
                participantContextProvider, requestParticipantContext);
    }

    @Test
    @DisplayName("serves a path-routed document from the request participant context")
    void servesParticipantDocument() {
        HttpServletRequest request = new MockHttpServletRequest("GET", "/tenant-a/did.json");
        when(requestParticipantContext.require(request)).thenReturn(TENANT_PARTICIPANT);
        when(didDocumentService.provideDidDocument(TENANT_PARTICIPANT)).thenReturn(DID_DOCUMENT);

        ResponseEntity<DidDocument> response = controller.serveParticipantDidDocument(request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(DID_DOCUMENT, response.getBody());
        verify(didDocumentService).provideDidDocument(TENANT_PARTICIPANT);
    }

    @Test
    @DisplayName("does not generate a document when the participant context is not found")
    void missingParticipantDoesNotGenerateDocument() {
        HttpServletRequest request = new MockHttpServletRequest("GET", "/missing/did.json");
        when(requestParticipantContext.require(request))
                .thenThrow(new ParticipantNotFoundException("Participant not found"));

        assertThrows(ParticipantNotFoundException.class, () -> controller.serveParticipantDidDocument(request));

        verifyNoInteractions(didDocumentService);
    }

    @Test
    @DisplayName("serves the root well-known document for a fixed host-only DID")
    void servesRootWellKnownDocumentForHostOnlyDid() {
        dcpProperties.setConnectorDid("did:web:example.com");
        when(participantContextProvider.findEnabled("default")).thenReturn(Optional.of(DEFAULT_PARTICIPANT));
        when(didDocumentService.provideDidDocument(DEFAULT_PARTICIPANT)).thenReturn(DEFAULT_DID_DOCUMENT);

        ResponseEntity<DidDocument> response = controller.getDidDocument();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(DEFAULT_DID_DOCUMENT, response.getBody());
    }

    @Test
    @DisplayName("serves a fixed path DID from its exact configured route")
    void servesFixedPathDocument() {
        dcpProperties.setConnectorDid(FIXED_PATH_PARTICIPANT.did());
        when(participantContextProvider.findEnabled("default")).thenReturn(Optional.of(FIXED_PATH_PARTICIPANT));
        when(didDocumentService.provideDidDocument(FIXED_PATH_PARTICIPANT)).thenReturn(DID_DOCUMENT);

        ResponseEntity<DidDocument> response = controller.serveDidDocument();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(DID_DOCUMENT, response.getBody());
    }

    @Test
    @DisplayName("does not serve an unscoped document in path mode")
    void rootWellKnownDocumentIsNotServedInPathMode() {
        dcpProperties.getParticipant().setResolver(DcpProperties.ParticipantResolver.PATH);

        assertThrows(ParticipantNotFoundException.class, controller::getDidDocument);

        verifyNoInteractions(participantContextProvider, didDocumentService);
    }

    @Test
    @DisplayName("serves a fixed path DID from the root well-known compatibility route")
    void rootWellKnownDocumentIsServedAsFixedModeCompatibilityRoute() {
        dcpProperties.setConnectorDid("did:web:example.com:tenant-a");
        when(participantContextProvider.findEnabled("default")).thenReturn(Optional.of(FIXED_PATH_PARTICIPANT));
        when(didDocumentService.provideDidDocument(FIXED_PATH_PARTICIPANT)).thenReturn(DID_DOCUMENT);

        ResponseEntity<DidDocument> response = controller.getDidDocument();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(DID_DOCUMENT, response.getBody());
    }

    @Test
    @DisplayName("does not expose the fixed path root compatibility route when legacy endpoints are disabled")
    void rootWellKnownDocumentIsDisabledWithLegacyEndpoints() {
        dcpProperties.setConnectorDid("did:web:example.com:tenant-a");
        dcpProperties.setEnableLegacyEndpoints(false);

        assertThrows(ParticipantNotFoundException.class, controller::getDidDocument);

        verifyNoInteractions(participantContextProvider, didDocumentService);
    }

    private static ParticipantContext participant(String id, String did) {
        return new ParticipantContext(id, did, new SigningKeyReference("keys.p12", id), List.of(), Map.of(), null,
                ParticipantState.ENABLED);
    }
}
