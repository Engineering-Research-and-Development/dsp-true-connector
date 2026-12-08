package it.eng.dcp.common.service;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import it.eng.dcp.common.audit.DcpAuditEventType;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.service.audit.DcpAuditEventPublisher;
import it.eng.dcp.common.util.SelfSignedCertGenerator;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Enumeration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import static java.util.UUID.randomUUID;

/**
 * Service for managing cryptographic keys used in DCP operations.
 * Handles key loading, rotation, and JWK conversion.
 */
@Service
public class KeyService {
    private static final Logger log = LoggerFactory.getLogger(KeyService.class);
    private static final Map<Path, ReentrantLock> KEYSTORE_LOCKS = new ConcurrentHashMap<>();

    private final KeyMetadataService keyMetadataService;
    private final DcpAuditEventPublisher auditPublisher;

    @Autowired
    public KeyService(KeyMetadataService keyMetadataService, DcpAuditEventPublisher auditPublisher) {
        this.keyMetadataService = keyMetadataService;
        this.auditPublisher = auditPublisher;
    }

    // TTL for key cache in seconds (default: 1 day)
    private long keyCacheTtlSeconds = 86400;

    // CachedKey structure for caching with expiry - keyed by (keystorePath + alias)
    private static class CachedKey {
        final KeyPair keyPair;
        final Instant expiresAt;
        CachedKey(KeyPair keyPair, Instant expiresAt) {
            this.keyPair = keyPair;
            this.expiresAt = expiresAt;
        }
    }
    // Cache key format: "keystorePath::alias"
    private final Map<String, CachedKey> keyPairCache = new ConcurrentHashMap<>();

    static {
        Security.addProvider(new BouncyCastleProvider());
    }

    /**
     * Loads a key pair with caching and active alias resolution from metadata.
     * This is the primary method for loading key pairs that should be used by other methods.
     *
     * The method:
     * 1. Resolves the active alias from keyMetadataService (falls back to config alias)
     * 2. Checks cache for existing valid key pair
     * 3. Loads from keystore if not cached or expired
     * 4. Caches the loaded key pair with TTL
     *
     * @param config DidDocumentConfig containing keystore details
     * @return The loaded KeyPair for the active alias
     */
    public KeyPair loadKeyPairWithActiveAlias(DidDocumentConfig config) {
        return loadKeyPairWithActiveAlias(config, ParticipantContext.DEFAULT_ID);
    }

    /**
     * Loads the active key pair for the specified participant, falling back to its configured alias.
     *
     * @param config the participant's keystore configuration
     * @param participantContextId the owning participant context identifier
     * @return the active key pair
     */
    public KeyPair loadKeyPairWithActiveAlias(DidDocumentConfig config, String participantContextId) {
        String activeAlias = keyMetadataService.getActiveKeyMetadata(participantContextId)
                .map(KeyMetadata::getAlias)
                .orElse(config.getKeystoreAlias());
        return loadKeyPair(config, activeAlias);
    }

    /**
     * Loads the active key pair for a participant and initializes its key metadata on first use.
     *
     * <p>If the configured alias is absent from the keystore, a new DCP key pair is generated under that alias.
     *
     * @param config the participant's keystore configuration
     * @param participantContextId the owning participant context identifier
     * @return the active key pair
     */
    public KeyPair loadOrCreateKeyPair(DidDocumentConfig config, String participantContextId) {
        return withKeystoreLock(config.getKeystorePath(),
                () -> loadOrCreateKeyPairLocked(config, participantContextId));
    }

    private KeyPair loadOrCreateKeyPairLocked(DidDocumentConfig config, String participantContextId) {
        return keyMetadataService.getActiveKeyMetadata(participantContextId)
                .map(metadata -> loadKeyPair(config, metadata.getAlias()))
                .orElseGet(() -> initializeParticipantKey(config, participantContextId));
    }

    /**
     * Loads the key pair stored under the given alias, with caching.
     *
     * @param config DidDocumentConfig containing keystore details
     * @param activeAlias alias of the key entry to load, for example the alias of a recently retired key
     * @return The loaded KeyPair
     */
    public KeyPair loadKeyPair(DidDocumentConfig config, String activeAlias) {
        String cacheKey = config.getKeystorePath() + "::" + activeAlias;
        Instant now = Instant.now();

        // Check cache first
        CachedKey cached = keyPairCache.get(cacheKey);
        if (cached != null && cached.expiresAt.isAfter(now)) {
            return cached.keyPair;
        }

        // Load from keystore
        KeyPair loaded = loadKeyPairFromP12(config.getKeystorePath(), config.getKeystorePassword(), activeAlias);

        // Cache with TTL
        keyPairCache.put(cacheKey, new CachedKey(loaded, now.plusSeconds(keyCacheTtlSeconds)));

        return loaded;
    }

    private KeyPair loadKeyPairFromP12(String resourcePath, String password, String alias) {
        try {
            KeyStore keystore = loadExistingKeyStore(resourcePath, password);
            if (!keystore.containsAlias(alias)) {
                throw new IllegalStateException("Key alias '" + alias + "' was not found in the keystore");
            }
            PrivateKey privateKey = (PrivateKey) keystore.getKey(alias, password.toCharArray());
            Certificate cert = keystore.getCertificate(alias);
            if (privateKey == null || cert == null) {
                throw new IllegalStateException("Key alias '" + alias + "' does not contain a key pair");
            }
            return new KeyPair(cert.getPublicKey(), privateKey);
        } catch (Exception e) {
            throw new RuntimeException("Failed to load KeyPair from PKCS12", e);
        }
    }

    private KeyPair initializeParticipantKey(DidDocumentConfig config, String participantContextId) {
        String initialAlias = config.getKeystoreAlias();
        KeyStore keystore = loadKeyStoreForUpdate(config.getKeystorePath(), config.getKeystorePassword());
        try {
            if (!keystore.containsAlias(initialAlias)) {
                rotateAndPersistKeyPairLocked(config.getKeystorePath(), config.getKeystorePassword(), initialAlias);
            }
            keyMetadataService.saveNewKeyMetadata(participantContextId, initialAlias);
            return loadKeyPair(config, initialAlias);
        } catch (KeyStoreException e) {
            throw new IllegalStateException("Failed to initialize the participant signing key", e);
        }
    }

    private KeyStore loadExistingKeyStore(String keystorePath, String password) throws Exception {
        InputStream inputStream = openKeystore(keystorePath);
        if (inputStream == null) {
            throw new IOException("Keystore was not found at '" + keystorePath + "'");
        }
        try (InputStream stream = inputStream) {
            KeyStore keystore = KeyStore.getInstance("PKCS12");
            keystore.load(stream, password.toCharArray());
            return keystore;
        }
    }

    private KeyStore loadKeyStoreForUpdate(String keystorePath, String password) {
        try {
            InputStream inputStream = openKeystore(keystorePath);
            KeyStore keystore = KeyStore.getInstance("PKCS12");
            if (inputStream == null) {
                keystore.load(null, password.toCharArray());
                return keystore;
            }
            try (InputStream stream = inputStream) {
                keystore.load(stream, password.toCharArray());
            }
            return keystore;
        } catch (Exception e) {
            throw new RuntimeException("Failed to open PKCS12 keystore for update", e);
        }
    }

    private InputStream openKeystore(String keystorePath) throws IOException {
        Path writablePath = writableKeystorePath(keystorePath);
        if (Files.isRegularFile(writablePath)) {
            return Files.newInputStream(writablePath);
        }
        return getClassLoader().getResourceAsStream(classpathResourceName(keystorePath));
    }

    private Path writableKeystorePath(String keystorePath) {
        if (!keystorePath.startsWith("classpath:")) {
            return Path.of(keystorePath);
        }
        String resourcePath = classpathResourceName(keystorePath);
        Path relativePath = Path.of(resourcePath).normalize();
        if (relativePath.isAbsolute() || relativePath.startsWith("..")) {
            throw new IllegalArgumentException("Classpath keystore overlay must stay under the working directory");
        }
        return Path.of(System.getProperty("user.dir")).resolve(relativePath);
    }

    private String classpathResourceName(String keystorePath) {
        String resourcePath = keystorePath.startsWith("classpath:")
                ? keystorePath.substring("classpath:".length()) : keystorePath;
        while (resourcePath.startsWith("/")) {
            resourcePath = resourcePath.substring(1);
        }
        return resourcePath;
    }

    /**
     * Invalidates all cached keys.
     * Useful for clearing cache after key rotation or configuration changes.
     */
    public void invalidateAllCache() {
        keyPairCache.clear();
    }

    /**
     * Gets the current key pair for the given config, loading it from default location if not already loaded.
     *
     * @deprecated Use {@link #loadKeyPairWithActiveAlias(DidDocumentConfig)} instead for proper caching and alias resolution
     * @param config DidDocumentConfig containing keystore details
     * @return The current KeyPair
     */
    @Deprecated
    public KeyPair getKeyPair(DidDocumentConfig config) {
        return loadKeyPairWithActiveAlias(config);
    }

    /**
     * Generates a key ID (kid) from the public key using SHA-256 hash.
     * Loads the key pair if not provided.
     *
     * @param config DidDocumentConfig containing keystore details
     * @return Base64-URL encoded key ID
     */
    public String getKidFromPublicKey(DidDocumentConfig config) {
        KeyPair keyPair = loadKeyPairWithActiveAlias(config);
        return getKidFromPublicKey(config, keyPair);
    }

    /**
     * Generates a key ID (kid) from the provided public key using SHA-256 hash.
     *
     * @param config DidDocumentConfig containing keystore details (for context)
     * @param keyPair The key pair to use
     * @return Base64-URL encoded key ID
     */
    public String getKidFromPublicKey(DidDocumentConfig config, KeyPair keyPair) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(keyPair.getPublic().getEncoded());
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (Exception e) {
            throw new RuntimeException("Failed to generate kid", e);
        }
    }

    /**
     * Returns a Nimbus ECKey containing public and private parts suitable for signing.
     * Loads the key pair if not provided.
     *
     * @param config DidDocumentConfig containing keystore details
     * @return ECKey for signing
     */
    public ECKey getSigningJwk(DidDocumentConfig config) {
        KeyPair kp = loadKeyPairWithActiveAlias(config);
        return getSigningJwk(config, kp);
    }

    /**
     * Returns a Nimbus ECKey containing public and private parts suitable for signing.
     * Uses the provided key pair and does not perform any loading.
     *
     * @param config DidDocumentConfig containing keystore details (for context)
     * @param keyPair The key pair to use
     * @return ECKey for signing
     */
    public ECKey getSigningJwk(DidDocumentConfig config, KeyPair keyPair) {
        try {
            if (keyPair == null) throw new IllegalStateException("No KeyPair available");
            ECPublicKey pub = (ECPublicKey) keyPair.getPublic();
            ECPrivateKey priv = (ECPrivateKey) keyPair.getPrivate();
            return new ECKey.Builder(Curve.forECParameterSpec(pub.getParams()), pub)
                    .privateKey(priv)
                    .keyID(getKidFromPublicKey(config, keyPair))
                    .build();
        } catch (Exception e) {
            throw new RuntimeException("Failed to build signing JWK", e);
        }
    }

    /**
     * Converts a BigInteger to Base64-URL encoded string, removing leading zeros.
     *
     * @param value The BigInteger value
     * @return Base64-URL encoded string
     */
    private String toBase64Url(BigInteger value) {
        byte[] bytes = value.toByteArray();
        // Remove leading zero byte if present
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] tmp = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, tmp, 0, tmp.length);
            bytes = tmp;
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Converts the current public key to JWK (JSON Web Key) format.
     * Loads the key pair if not provided.
     *
     * @param config DidDocumentConfig containing keystore details
     * @return Map containing JWK parameters
     */
    public Map<String, Object> convertPublicKeyToJWK(DidDocumentConfig config) {
        KeyPair kp = loadKeyPairWithActiveAlias(config);
        return convertPublicKeyToJWK(config, kp);
    }

    /**
     * Converts the provided public key to JWK (JSON Web Key) format.
     *
     * @param config DidDocumentConfig containing keystore details (for context)
     * @param keyPair The key pair to use
     * @return Map containing JWK parameters
     */
    public Map<String, Object> convertPublicKeyToJWK(DidDocumentConfig config, KeyPair keyPair) {
        String x = toBase64Url(((ECPublicKey) keyPair.getPublic()).getW().getAffineX());
        String y = toBase64Url(((ECPublicKey) keyPair.getPublic()).getW().getAffineY());
        String kid = config.getDid() + "#" + getKidFromPublicKey(config, keyPair);
        return Map.of(
                "kty", "EC",
                "use", "sig",
                "crv", "P-256",
                "kid", kid,
                "x", x,
                "y", y);
    }

    /**
     * Rotates the key pair and persists it to the keystore.
     *
     * @param keystorePath Path to the keystore file
     * @param password     Keystore password
     * @param aliasPrefix  New key alias
     */
    public void rotateAndPersistKeyPair(String keystorePath, String password, String aliasPrefix) {
        withKeystoreLock(keystorePath, () -> {
            rotateAndPersistKeyPairLocked(keystorePath, password, aliasPrefix);
            return null;
        });
    }

    private void rotateAndPersistKeyPairLocked(String keystorePath, String password, String aliasPrefix) {
        log.debug("Starting key rotation: keystorePath={}, aliasPrefix={}", keystorePath, aliasPrefix);
        try {
            // Generate new EC key pair
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair newKeyPair = kpg.generateKeyPair();
            log.debug("Generated new EC key pair");

            KeyStore ks = loadKeyStoreForUpdate(keystorePath, password);
            String subjectDn = "CN=DidKey"; // fallback subject
            Enumeration<String> aliases = ks.aliases();
            if (aliases.hasMoreElements()) {
                String existingAlias = aliases.nextElement();
                Certificate existingCert = ks.getCertificate(existingAlias);
                if (existingCert instanceof X509Certificate x509) {
                    subjectDn = x509.getSubjectX500Principal().getName();
                    log.debug("Preserved subject DN from existing certificate: {}", subjectDn);
                }
            }
            // Generate self-signed certificate with preserved subject
            Certificate cert = SelfSignedCertGenerator.generate(subjectDn, newKeyPair);
            log.debug("Generated self-signed certificate for new key");
            // Generate new alias
            log.debug("Using new alias: {}", aliasPrefix);
            // Add new key/cert to keystore
            ks.setKeyEntry(aliasPrefix, newKeyPair.getPrivate(), password.toCharArray(), new Certificate[]{cert});
            log.debug("Added new key entry to keystore under alias: {}", aliasPrefix);
            storeKeyStore(ks, keystorePath, password);
            log.debug("Stored updated keystore to {}", keystorePath);
        } catch (Exception e) {
            log.error("Failed to rotate and persist KeyPair: {}", e.getMessage(), e);
            auditPublisher.publishEvent(
                    DcpAuditEventType.KEY_ROTATED,
                    "Key rotation failed for alias prefix '" + aliasPrefix + "': " + e.getMessage(),
                    "common",
                    null, null, null,
                    aliasPrefix, Map.of("error", e.getMessage(),
                            "success", false));
            throw new RuntimeException("Failed to rotate and persist KeyPair", e);
        }
    }

    private void storeKeyStore(KeyStore keystore, String keystorePath, String password) throws Exception {
        Path target = writableKeystorePath(keystorePath).toAbsolutePath();
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String prefix = target.getFileName().toString();
        if (prefix.length() < 3) {
            prefix = "dcp-" + prefix;
        }
        Path temporaryPath = Files.createTempFile(parent, prefix, ".tmp");
        try {
            try (OutputStream outputStream = Files.newOutputStream(temporaryPath)) {
                keystore.store(outputStream, password.toCharArray());
            }
            try {
                Files.move(temporaryPath, target, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporaryPath, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporaryPath);
        }
    }

    /**
     * Generates a new EC key pair using the secp256r1 curve.
     *
     * @return The generated KeyPair
     * @throws NoSuchAlgorithmException     if EC algorithm is not available
     * @throws InvalidAlgorithmParameterException if the curve parameters are invalid
     * @throws NoSuchProviderException      if BouncyCastle provider is not available
     */
    private KeyPair generateEcKeyPair() throws NoSuchAlgorithmException, InvalidAlgorithmParameterException, NoSuchProviderException {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("EC", "BC");
        ECGenParameterSpec ecSpec = new ECGenParameterSpec("secp256r1");
        keyGen.initialize(ecSpec, new SecureRandom());
        return keyGen.generateKeyPair();
    }

    /**
     * Generates a new EC key using Nimbus library.
     *
     * @return The generated ECKey
     */
    public ECKey generateEcKey() {
        try {
            return new ECKeyGenerator(Curve.P_256)
                    .keyID(randomUUID().toString())
                    .keyUse(KeyUse.SIGNATURE)
                    .generate();
        } catch (JOSEException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Rotates the EC key, persists it in the keystore, and updates key metadata in MongoDB.
     *
     * @param keystorePath Path to the PKCS12 keystore file
     * @param password     Keystore password
     * @param exitingAlias The existing alias to base the new alias on
     * @return The new key alias
     */
    @Transactional
    public String rotateKeyAndUpdateMetadata(String keystorePath, String password, String exitingAlias) {
        DidDocumentConfig config = DidDocumentConfig.builder()
                .keystorePath(keystorePath)
                .keystorePassword(password)
                .keystoreAlias(exitingAlias)
                .build();
        return rotateKeyAndUpdateMetadata(config, ParticipantContext.DEFAULT_ID);
    }

    /**
     * Rotates a participant's signing key and updates its scoped key metadata.
     *
     * @param config the participant's keystore configuration
     * @param participantContextId the owning participant context identifier
     * @return the alias of the new key
     */
    @Transactional
    public String rotateKeyAndUpdateMetadata(DidDocumentConfig config, String participantContextId) {
        return withKeystoreLock(config.getKeystorePath(),
                () -> rotateKeyAndUpdateMetadataLocked(config, participantContextId));
    }

    private String rotateKeyAndUpdateMetadataLocked(DidDocumentConfig config, String participantContextId) {
        loadOrCreateKeyPairLocked(config, participantContextId);
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String alias = config.getKeystoreAlias() + "-" + timestamp + "-" + randomUUID().toString().substring(0, 8);

        // Rotate and persist the new key
        rotateAndPersistKeyPairLocked(config.getKeystorePath(), config.getKeystorePassword(), alias);

        keyMetadataService.saveNewKeyMetadata(participantContextId, alias);

        // Invalidate cache to ensure fresh keys are loaded
        invalidateAllCache();

        auditPublisher.publishEvent(
                DcpAuditEventType.KEY_ROTATED,
                "Signing key rotated, new alias: " + alias,
                "common",
                null, null, null,
                alias, null);

        return alias;
    }

    private <T> T withKeystoreLock(String keystorePath, Supplier<T> operation) {
        Path keystoreFile = writableKeystorePath(keystorePath).toAbsolutePath().normalize();
        Path fileName = keystoreFile.getFileName();
        if (fileName == null) {
            throw new IllegalArgumentException("DCP keystore path must name a file");
        }
        ReentrantLock processLock = KEYSTORE_LOCKS.computeIfAbsent(keystoreFile, ignored -> new ReentrantLock());
        processLock.lock();
        try {
            Path parent = keystoreFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path lockFile = keystoreFile.resolveSibling(fileName + ".lock");
            try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock lock = channel.lock()) {
                return operation.get();
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to lock DCP keystore '" + keystorePath + "'", e);
        } finally {
            processLock.unlock();
        }
    }

    // For testability: allow mocking the classloader
    protected ClassLoader getClassLoader() {
        return getClass().getClassLoader();
    }
}
