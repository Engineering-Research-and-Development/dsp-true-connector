package it.eng.tools.service;

import java.util.Optional;

/**
 * Policy that constrains the {@code participantId} a tenant may be created with.
 *
 * <p>The default policy imposes no constraint. A runtime that derives participant identifiers from
 * the tenant identifier (for example a DID per tenant) can register a bean of this type.
 */
@FunctionalInterface
public interface TenantParticipantIdPolicy {

    /**
     * Returns the participant ID a tenant must have.
     *
     * @param tenantId the tenant identifier
     * @return the expected participant ID, or empty when no constraint applies
     */
    Optional<String> expectedParticipantId(String tenantId);
}
