package it.eng.connector.dcp;

import com.nimbusds.jose.jwk.ECKey;
import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantKeyProvider;
import it.eng.dcp.common.participant.SigningKeyReference;
import it.eng.dcp.common.service.KeyMetadataService;
import it.eng.dcp.common.service.KeyService;
import lombok.extern.slf4j.Slf4j;

import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;

/**
 * Provides distinct DCP signing keys for connector tenant participants.
 */
@Slf4j
public class TenantParticipantKeyProvider implements ParticipantKeyProvider {

    private final KeyService keyService;
    private final KeyMetadataService keyMetadataService;
    private final DidDocumentConfig didDocumentConfig;
    private final DcpProperties dcpProperties;

    /**
     * Creates the tenant key provider.
     *
     * @param keyService key loading and rotation service
     * @param keyMetadataService participant-scoped key lifecycle metadata
     * @param didDocumentConfig the connector DCP keystore configuration
     * @param dcpProperties DCP grace-period configuration
     */
    public TenantParticipantKeyProvider(KeyService keyService,
                                        KeyMetadataService keyMetadataService,
                                        DidDocumentConfig didDocumentConfig,
                                        DcpProperties dcpProperties) {
        this.keyService = keyService;
        this.keyMetadataService = keyMetadataService;
        this.didDocumentConfig = didDocumentConfig;
        this.dcpProperties = dcpProperties;
    }

    /**
     * Returns the active signing key for a tenant.
     *
     * @param participant the tenant participant
     * @return the active signing key
     * @throws IllegalArgumentException if the participant is disabled or does not use a tenant key reference
     */
    @Override
    public ECKey activeSigningKey(ParticipantContext participant) {
        DidDocumentConfig config = participantConfig(participant);
        KeyPair active = keyService.loadOrCreateKeyPair(config, participant.id());
        return keyService.getSigningJwk(config, active);
    }

    /**
     * Returns the active and recently retired public keys for a tenant.
     *
     * @param participant the tenant participant
     * @return the keys to publish, with the active key first
     * @throws IllegalArgumentException if the participant is disabled or does not use a tenant key reference
     */
    @Override
    public List<PublishedKey> publishedKeys(ParticipantContext participant) {
        DidDocumentConfig config = participantConfig(participant);
        List<PublishedKey> keys = new ArrayList<>();
        KeyPair active = keyService.loadOrCreateKeyPair(config, participant.id());
        keys.add(toPublishedKey(config, active, true));
        for (KeyMetadata retired : keyMetadataService.getRecentlyRetiredKeys(
                participant.id(), dcpProperties.getKeyGracePeriod())) {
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
     * Rotates the signing key of a tenant.
     *
     * @param participant the tenant participant
     * @return the new key alias
     * @throws IllegalArgumentException if the participant is disabled or does not use a tenant key reference
     */
    @Override
    public String rotate(ParticipantContext participant) {
        DidDocumentConfig config = participantConfig(participant);
        return keyService.rotateKeyAndUpdateMetadata(config, participant.id());
    }

    private DidDocumentConfig participantConfig(ParticipantContext participant) {
        if (participant == null || !participant.isEnabled()) {
            throw new IllegalArgumentException("Participant is not served by the tenant key provider");
        }
        SigningKeyReference keyReference = participant.signingKey();
        if (!didDocumentConfig.getKeystorePath().equals(keyReference.keystorePath())
                || !TenantParticipantContextProvider.tenantKeyAlias(
                        didDocumentConfig.getKeystoreAlias(), participant.id()).equals(keyReference.alias())) {
            throw new IllegalArgumentException("Participant is not served by the tenant key provider");
        }
        return DidDocumentConfig.builder()
                .did(participant.did())
                .keystorePath(keyReference.keystorePath())
                .keystorePassword(didDocumentConfig.getKeystorePassword())
                .keystoreAlias(keyReference.alias())
                .build();
    }

    private PublishedKey toPublishedKey(DidDocumentConfig config, KeyPair keyPair, boolean active) {
        return new PublishedKey(keyService.getKidFromPublicKey(config, keyPair),
                keyService.convertPublicKeyToJWK(config, keyPair), active);
    }
}
