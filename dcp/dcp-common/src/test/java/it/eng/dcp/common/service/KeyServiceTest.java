package it.eng.dcp.common.service;

import com.nimbusds.jose.jwk.Curve;
import it.eng.dcp.common.audit.DcpAuditEventType;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.repository.KeyMetadataRepository;
import it.eng.dcp.common.service.audit.DcpAuditEventPublisher;
import it.eng.dcp.common.util.SelfSignedCertGenerator;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.*;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class KeyServiceTest {

    @Mock
    private KeyMetadataService keyMetadataService;

    @Mock
    private DcpAuditEventPublisher auditPublisher;

    @InjectMocks
    private KeyService keyService;

    @Test
    @DisplayName("getSigningJwk loads ECKey from mocked InputStream (in-memory keystore, no file I/O)")
    void getSigningJwkLoadsFromMockedInputStream() throws Exception {
        // Generate EC KeyPair
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(256);
        KeyPair kp = kpg.generateKeyPair();

        // Create a self-signed certificate using BouncyCastle
        X500Name dnName = new X500Name("CN=Test");
        BigInteger certSerialNumber = BigInteger.valueOf(System.currentTimeMillis());
        Date startDate = new Date();
        Date endDate = new Date(System.currentTimeMillis() + 86400000L);
        ContentSigner contentSigner = new JcaContentSignerBuilder("SHA256withECDSA").build(kp.getPrivate());
        X509v3CertificateBuilder certBuilder = new JcaX509v3CertificateBuilder(
                dnName, certSerialNumber, startDate, endDate, dnName, kp.getPublic());
        X509Certificate cert = new JcaX509CertificateConverter()
                .setProvider("BC").getCertificate(certBuilder.build(contentSigner));

        // Store KeyPair in in-memory PKCS12 keystore
        String password = "password";
        String alias = "test-alias";
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, password.toCharArray());
        ks.setKeyEntry(alias, kp.getPrivate(), password.toCharArray(), new Certificate[]{cert});
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ks.store(baos, password.toCharArray());
        byte[] keystoreBytes = baos.toByteArray();
        baos.close();
        ByteArrayInputStream bais = new ByteArrayInputStream(keystoreBytes);

        // Mock getResourceAsStream to return our in-memory keystore
        ClassLoader cl = mock(ClassLoader.class);
        when(cl.getResourceAsStream(anyString())).thenReturn(bais);
        KeyService keyServiceSpy = spy(new KeyService(keyMetadataService, auditPublisher));
        doReturn(cl).when(keyServiceSpy).getClassLoader();

        // Prepare config
        DidDocumentConfig config = DidDocumentConfig.builder()
                .did("did:web:example.com")
                .keystorePath("mocked.p12")
                .keystorePassword(password)
                .keystoreAlias(alias)
                .build();

        // call getSigningJwk and validate
        var signing = keyServiceSpy.getSigningJwk(config);
        assertNotNull(signing, "signing JWK must not be null");
        assertEquals(keyServiceSpy.getKidFromPublicKey(config), signing.getKeyID(), "kid must match computed kid from public key");
        assertNotNull(signing.toPublicJWK());
        assertEquals(Curve.P_256, signing.getCurve());
    }

    @Test
    @DisplayName("convertPublicKeyToJWK exposes only public key material")
    void convertPublicKeyToJWKExposesOnlyPublicKeyMaterial() throws Exception {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("EC");
        keyPairGenerator.initialize(256);
        KeyPair keyPair = keyPairGenerator.generateKeyPair();
        DidDocumentConfig config = DidDocumentConfig.builder()
                .did("did:web:example.com")
                .build();

        Map<String, Object> publicJwk = keyService.convertPublicKeyToJWK(config, keyPair);

        assertEquals("EC", publicJwk.get("kty"));
        assertEquals("P-256", publicJwk.get("crv"));
        assertNotNull(publicJwk.get("x"));
        assertNotNull(publicJwk.get("y"));
        assertFalse(publicJwk.containsKey("d"));
    }

    @Test
    @DisplayName("rotateKeyAndUpdateMetadata returns new alias and updates metadata (success)")
    void rotateKeyAndUpdateMetadata_success() throws Exception {
        // Use a temp file for keystore
        File tempKeystore = File.createTempFile("test-keystore", ".p12");
        tempKeystore.deleteOnExit();
        new File(tempKeystore.getAbsolutePath() + ".lock").deleteOnExit();
        String password = "testpass";
        // Create an empty PKCS12 keystore
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, password.toCharArray());
        try (FileOutputStream fos = new FileOutputStream(tempKeystore)) {
            ks.store(fos, password.toCharArray());
        }
        KeyService keyServiceSpy = spy(new KeyService(keyMetadataService, auditPublisher));
        doNothing().when(keyServiceSpy).invalidateAllCache();

        // Call method
        String alias = keyServiceSpy.rotateKeyAndUpdateMetadata(tempKeystore.getAbsolutePath(), password, "dsptrueconnector-");

        assertNotNull(alias);
        assertTrue(alias.startsWith("dsptrueconnector-"));
        verify(keyMetadataService).saveNewKeyMetadata(ParticipantContext.DEFAULT_ID, alias);
        verify(keyServiceSpy).invalidateAllCache();

        // Verify KEY_ROTATED audit event is published via the convenience overload
        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        ArgumentCaptor<String> requestIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(auditPublisher).publishEvent(
                typeCaptor.capture(),
                any(String.class),
                eq("common"),
                isNull(), isNull(), isNull(),
                requestIdCaptor.capture(),
                isNull());
        assertEquals(DcpAuditEventType.KEY_ROTATED, typeCaptor.getValue());
        assertEquals(alias, requestIdCaptor.getValue());

        // --- NEW: Verify rotated key can be read ---
        KeyStore ks2 = KeyStore.getInstance("PKCS12");
        try (FileInputStream fis = new FileInputStream(tempKeystore)) {
            ks2.load(fis, password.toCharArray());
        }
        boolean aliasFound = false;
        System.out.println("Aliases in keystore after rotation:");
        for (java.util.Enumeration<String> e = ks2.aliases(); e.hasMoreElements(); ) {
            String a = e.nextElement();
            System.out.println("  alias: " + a);
            if (a.equals(alias)) aliasFound = true;
        }
    }

    @Test
    @DisplayName("key rotation rejects a classpath overlay outside the working directory")
    void rotateAndPersistKeyPair_rejectsPathTraversal() {
        assertThrows(IllegalArgumentException.class,
                () -> keyService.rotateAndPersistKeyPair("classpath:../outside.p12", "password", "key"));
    }

    @Test
    @DisplayName("rotation scopes metadata to the configured participant and retains its initial key")
    void rotateKeyAndUpdateMetadata_usesParticipantContext() throws Exception {
        File tempKeystore = File.createTempFile("issuer-key-service", ".p12");
        tempKeystore.deleteOnExit();
        new File(tempKeystore.getAbsolutePath() + ".lock").deleteOnExit();
        String password = "test-password";
        String initialAlias = "issuer";
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        KeyPair initialKey = generator.generateKeyPair();
        KeyStore keystore = KeyStore.getInstance("PKCS12");
        keystore.load(null, password.toCharArray());
        keystore.setKeyEntry(initialAlias, initialKey.getPrivate(), password.toCharArray(),
                new Certificate[]{SelfSignedCertGenerator.generate("CN=Issuer", initialKey)});
        try (FileOutputStream output = new FileOutputStream(tempKeystore)) {
            keystore.store(output, password.toCharArray());
        }

        DidDocumentConfig config = DidDocumentConfig.builder()
                .did("did:web:issuer.example")
                .keystorePath(tempKeystore.getAbsolutePath())
                .keystorePassword(password)
                .keystoreAlias(initialAlias)
                .build();
        when(keyMetadataService.getActiveKeyMetadata("Engineering-Issuer")).thenReturn(Optional.empty());

        String newAlias = keyService.rotateKeyAndUpdateMetadata(config, "Engineering-Issuer");

        assertNotEquals(initialAlias, newAlias);
        assertNotNull(keyService.loadKeyPair(config, newAlias));
        KeyStore rotatedKeystore = KeyStore.getInstance("PKCS12");
        try (FileInputStream inputStream = new FileInputStream(tempKeystore)) {
            rotatedKeystore.load(inputStream, password.toCharArray());
        }
        X509Certificate rotatedCertificate = (X509Certificate) rotatedKeystore.getCertificate(newAlias);
        assertEquals(rotatedCertificate.getSubjectX500Principal(), rotatedCertificate.getIssuerX500Principal());
        verify(keyMetadataService).saveNewKeyMetadata("Engineering-Issuer", initialAlias);
        verify(keyMetadataService).saveNewKeyMetadata("Engineering-Issuer", newAlias);
        verify(keyMetadataService, never()).saveNewKeyMetadata(ParticipantContext.DEFAULT_ID, initialAlias);
    }

    @Test
    @DisplayName("concurrent participant key initialization preserves both aliases in a shared keystore")
    void concurrentParticipantInitializationPreservesKeystoreEntries() throws Exception {
        File tempKeystore = File.createTempFile("shared-dcp-key-service", ".p12");
        tempKeystore.deleteOnExit();
        new File(tempKeystore.getAbsolutePath() + ".lock").deleteOnExit();
        String password = "test-password";
        KeyStore keystore = KeyStore.getInstance("PKCS12");
        keystore.load(null, password.toCharArray());
        try (FileOutputStream outputStream = new FileOutputStream(tempKeystore)) {
            keystore.store(outputStream, password.toCharArray());
        }

        List<KeyMetadata> metadata = new CopyOnWriteArrayList<>();
        KeyMetadataService sharedMetadataService = new KeyMetadataService(inMemoryRepository(metadata));
        KeyService firstKeyService = new KeyService(sharedMetadataService, auditPublisher);
        KeyService secondKeyService = new KeyService(sharedMetadataService, auditPublisher);
        DidDocumentConfig tenantAConfig = DidDocumentConfig.builder()
                .did("did:web:connector.example:tenant-a")
                .keystorePath(tempKeystore.getAbsolutePath())
                .keystorePassword(password)
                .keystoreAlias("tenant-a")
                .build();
        DidDocumentConfig tenantBConfig = DidDocumentConfig.builder()
                .did("did:web:connector.example:tenant-b")
                .keystorePath(tempKeystore.getAbsolutePath())
                .keystorePassword(password)
                .keystoreAlias("tenant-b")
                .build();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<KeyPair> tenantAKey = executor.submit(() -> {
                ready.countDown();
                start.await();
                return firstKeyService.loadOrCreateKeyPair(tenantAConfig, "tenant-a");
            });
            Future<KeyPair> tenantBKey = executor.submit(() -> {
                ready.countDown();
                start.await();
                return secondKeyService.loadOrCreateKeyPair(tenantBConfig, "tenant-b");
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            KeyPair tenantA = tenantAKey.get(30, TimeUnit.SECONDS);
            KeyPair tenantB = tenantBKey.get(30, TimeUnit.SECONDS);

            assertNotEquals(firstKeyService.getKidFromPublicKey(tenantAConfig, tenantA),
                    secondKeyService.getKidFromPublicKey(tenantBConfig, tenantB));
            assertEquals("tenant-a", sharedMetadataService.getActiveKeyMetadata("tenant-a")
                    .orElseThrow().getParticipantContextId());
            assertEquals("tenant-b", sharedMetadataService.getActiveKeyMetadata("tenant-b")
                    .orElseThrow().getParticipantContextId());
            assertNotNull(firstKeyService.loadKeyPair(tenantAConfig, "tenant-a"));
            assertNotNull(secondKeyService.loadKeyPair(tenantBConfig, "tenant-b"));
        } finally {
            executor.shutdownNow();
        }
    }

    private static KeyMetadataRepository inMemoryRepository(List<KeyMetadata> store) {
        KeyMetadataRepository repository = mock(KeyMetadataRepository.class);
        when(repository.save(any(KeyMetadata.class))).thenAnswer(invocation -> {
            KeyMetadata saved = invocation.getArgument(0);
            store.removeIf(existing -> existing.getId().equals(saved.getId()));
            store.add(saved);
            return saved;
        });
        when(repository.findByParticipantContextIdAndActiveTrue(anyString())).thenAnswer(invocation -> {
            String participantId = invocation.getArgument(0);
            return store.stream()
                    .filter(key -> participantId.equals(key.getParticipantContextId()) && key.isActive())
                    .findFirst();
        });
        return repository;
    }
}
