package it.eng.dcp.common.participant;

import com.nimbusds.jose.jwk.ECKey;
import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.service.KeyMetadataService;
import it.eng.dcp.common.service.KeyService;
import lombok.extern.slf4j.Slf4j;

import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;

/**
 * Provides signing keys for participant contexts that reference keys in a DCP keystore.
 */
@Slf4j
public class ContextParticipantKeyProvider implements ParticipantKeyProvider {

    private final KeyService keyService;
    private final KeyMetadataService keyMetadataService;
    private final DidDocumentConfig didDocumentConfig;
    private final DcpProperties properties;

    /**
     * Creates a provider for contexts that use the configured keystore password.
     *
     * @param keyService key loading and rotation service
     * @param keyMetadataService participant-scoped key lifecycle metadata
     * @param didDocumentConfig the base DCP keystore configuration
     * @param properties DCP key grace-period configuration
     */
    public ContextParticipantKeyProvider(KeyService keyService,
                                         KeyMetadataService keyMetadataService,
                                         DidDocumentConfig didDocumentConfig,
                                         DcpProperties properties) {
        this.keyService = keyService;
        this.keyMetadataService = keyMetadataService;
        this.didDocumentConfig = didDocumentConfig;
        this.properties = properties;
    }

    /**
     * Returns the active signing key for a participant.
     *
     * @param participant the participant context
     * @return the active signing key
     * @throws IllegalArgumentException if the participant is null or disabled
     */
    @Override
    public ECKey activeSigningKey(ParticipantContext participant) {
        DidDocumentConfig config = participantConfig(participant);
        KeyPair active = keyService.loadOrCreateKeyPair(config, participant.id());
        return keyService.getSigningJwk(config, active);
    }

    /**
     * Returns the active and recently retired public keys for a participant.
     *
     * @param participant the participant context
     * @return the keys to publish, with the active key first
     * @throws IllegalArgumentException if the participant is null or disabled
     */
    @Override
    public List<PublishedKey> publishedKeys(ParticipantContext participant) {
        DidDocumentConfig config = participantConfig(participant);
        List<PublishedKey> keys = new ArrayList<>();
        KeyPair active = keyService.loadOrCreateKeyPair(config, participant.id());
        keys.add(toPublishedKey(config, active, true));
        for (KeyMetadata retired : keyMetadataService.getRecentlyRetiredKeys(
                participant.id(), properties.getKeyGracePeriod())) {
            try {
                keys.add(toPublishedKey(config, keyService.loadKeyPair(config, retired.getAlias()), false));
            } catch (RuntimeException e) {
                log.warn("Retired key '{}' for participant '{}' cannot be loaded and is not published: {}",
                        retired.getAlias(), participant.id(), e.getMessage());
            }
        }
        return keys;
    }

    /**
     * Rotates a participant's signing key.
     *
     * @param participant the participant context
     * @return the alias of the new key
     * @throws IllegalArgumentException if the participant is null or disabled
     */
    @Override
    public String rotate(ParticipantContext participant) {
        DidDocumentConfig config = participantConfig(participant);
        return keyService.rotateKeyAndUpdateMetadata(config, participant.id());
    }

    private DidDocumentConfig participantConfig(ParticipantContext participant) {
        if (participant == null || !participant.isEnabled()) {
            throw new IllegalArgumentException("Participant is not served by the context key provider");
        }
        SigningKeyReference reference = participant.signingKey();
        return DidDocumentConfig.builder()
                .did(participant.did())
                .keystorePath(reference.keystorePath())
                .keystorePassword(didDocumentConfig.getKeystorePassword())
                .keystoreAlias(reference.alias())
                .build();
    }

    private PublishedKey toPublishedKey(DidDocumentConfig config, KeyPair keyPair, boolean active) {
        return new PublishedKey(keyService.getKidFromPublicKey(config, keyPair),
                keyService.convertPublicKeyToJWK(config, keyPair), active);
    }
}
