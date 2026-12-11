package it.eng.connector.dcp;

import it.eng.tools.repository.TenantRepository;
import it.eng.tools.service.TenantParticipantIdPolicy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

/**
 * Logs one warning per enabled tenant whose participant ID differs from the one the policy expects.
 */
@Slf4j
public class TenantParticipantIdMismatchReporter {

    private final TenantRepository tenantRepository;
    private final TenantParticipantIdPolicy policy;

    /**
     * Creates the reporter.
     *
     * @param tenantRepository the tenant registry
     * @param policy the tenant participant ID policy
     */
    public TenantParticipantIdMismatchReporter(TenantRepository tenantRepository, TenantParticipantIdPolicy policy) {
        this.tenantRepository = tenantRepository;
        this.policy = policy;
    }

    /**
     * Reports mismatching enabled tenants once the application has started.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void reportMismatches() {
        tenantRepository.findAll().stream()
                .filter(tenant -> tenant.isEnabled())
                .forEach(tenant -> policy.expectedParticipantId(tenant.getId())
                        .filter(expected -> !expected.equals(tenant.getParticipantId()))
                        .ifPresent(expected -> log.warn(
                                "Tenant '{}' has participantId '{}' but the expected DID is '{}'",
                                tenant.getId(), tenant.getParticipantId(), expected)));
    }
}
