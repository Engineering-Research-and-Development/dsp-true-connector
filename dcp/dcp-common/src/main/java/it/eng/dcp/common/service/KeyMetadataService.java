package it.eng.dcp.common.service;

import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.repository.KeyMetadataRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Service for managing cryptographic key metadata.
 * Handles key lifecycle including activation, archiving, and rotation.
 */
@Service
public class KeyMetadataService {

    private final KeyMetadataRepository repository;

    public KeyMetadataService(KeyMetadataRepository repository) {
        this.repository = repository;
    }

    /**
     * Saves new key metadata and archives the previous active key.
     *
     * @param participantContextId the owning participant context identifier
     * @param alias                The alias of the new key
     * @return The saved KeyMetadata
     */
     @Transactional
    public KeyMetadata saveNewKeyMetadata(String participantContextId, String alias) {
        // Mark previous active key as inactive and archived (preserve its id for revocation checks)
        repository.findByParticipantContextIdAndActiveTrue(participantContextId).ifPresent(meta -> {
            KeyMetadata archived = KeyMetadata.Builder.newInstance()
                    .id(meta.getId())
                    .participantContextId(meta.getParticipantContextId())
                    .alias(meta.getAlias())
                    .createdAt(meta.getCreatedAt())
                    .active(false)
                    .archived(true)
                    .archivedAt(meta.getArchivedAt() == null ? Instant.now() : meta.getArchivedAt())
                    .build();
            repository.save(archived);
        });

        // Create a brand new KeyMetadata with a fresh id
        KeyMetadata metadata = KeyMetadata.Builder.newInstance()
                .participantContextId(participantContextId)
                .alias(alias)
                .createdAt(Instant.now())
                .active(true)
                .archived(false)
                .build();
        return repository.save(metadata);
    }

    /**
     * Copies a legacy single-participant key history into its configured participant context.
     *
     * @param legacyParticipantContextId the legacy context that owns the existing metadata
     * @param participantContextId the configured participant context that will own the copied metadata
     * @param gracePeriod the period of retired keys to retain for DID-document publication
     * @return {@code true} when a legacy active key was copied
     */
    @Transactional
    public boolean migrateLegacyKeyMetadata(String legacyParticipantContextId,
                                            String participantContextId,
                                            Duration gracePeriod) {
        if (legacyParticipantContextId.equals(participantContextId)
                || repository.findByParticipantContextIdAndActiveTrue(participantContextId).isPresent()) {
            return false;
        }
        Optional<KeyMetadata> activeKey = repository.findByParticipantContextIdAndActiveTrue(
                legacyParticipantContextId);
        if (activeKey.isEmpty()) {
            return false;
        }
        getRecentlyRetiredKeys(legacyParticipantContextId, gracePeriod)
                .forEach(metadata -> rekeyKeyMetadata(participantContextId, metadata));
        rekeyKeyMetadata(participantContextId, activeKey.get());
        return true;
    }

    /**
     * Retrieves the currently active key metadata for the given participant context.
     *
     * @param participantContextId the owning participant context identifier
     * @return Optional containing the active KeyMetadata, or empty if none exists
     */
    public Optional<KeyMetadata> getActiveKeyMetadata(String participantContextId) {
        return repository.findByParticipantContextIdAndActiveTrue(participantContextId);
    }

    /**
     * Retrieves key metadata by alias for the given participant context.
     *
     * @param participantContextId the owning participant context identifier
     * @param alias                 The key alias to search for
     * @return Optional containing the KeyMetadata, or empty if not found
     */
    public Optional<KeyMetadata> getKeyMetadataByAlias(String participantContextId, String alias) {
        return repository.findByParticipantContextIdAndAlias(participantContextId, alias);
    }

    /**
     * Retrieves the keys that were retired within the given grace period, for the given participant context.
     *
     * @param participantContextId the owning participant context identifier
     * @param gracePeriod           how long a retired key counts as recently retired
     * @return the archived keys whose retirement is not older than the grace period, most recent first
     */
    public List<KeyMetadata> getRecentlyRetiredKeys(String participantContextId, Duration gracePeriod) {
        Instant threshold = Instant.now().minus(gracePeriod);
        return repository.findByParticipantContextIdAndArchivedTrue(participantContextId).stream()
                .filter(meta -> meta.getArchivedAt() != null && meta.getArchivedAt().isAfter(threshold))
                .sorted((a, b) -> b.getArchivedAt().compareTo(a.getArchivedAt()))
                .toList();
    }

    private void rekeyKeyMetadata(String targetParticipantContextId, KeyMetadata source) {
        if (repository.findByParticipantContextIdAndAlias(targetParticipantContextId, source.getAlias()).isPresent()) {
            return;
        }
        KeyMetadata migrated = KeyMetadata.Builder.newInstance()
                .id(source.getId())
                .participantContextId(targetParticipantContextId)
                .alias(source.getAlias())
                .createdAt(source.getCreatedAt())
                .active(source.isActive())
                .archived(source.isArchived())
                .archivedAt(source.getArchivedAt())
                .build();
        repository.save(migrated);
    }

}
