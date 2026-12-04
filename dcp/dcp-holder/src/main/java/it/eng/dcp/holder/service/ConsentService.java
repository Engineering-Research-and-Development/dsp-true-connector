package it.eng.dcp.holder.service;

import it.eng.dcp.common.util.DidUrlConverter;
import it.eng.dcp.holder.model.ConsentRecord;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal in-memory ConsentService used for enforcing consent prior to presentations.
 * This is a stub implementation for PH2; persistence can be added later.
 */
@Service
public class ConsentService {

    private final Map<ConsentKey, ConsentRecord> store = new ConcurrentHashMap<>();

    /**
     * Finds consent for a holder in one participant context.
     *
     * @param participantContextId the participant context ID
     * @param holderDid the holder DID
     * @return the consent if present
     */
    public Optional<ConsentRecord> findByHolderDid(String participantContextId, String holderDid) {
        Objects.requireNonNull(participantContextId, "participantContextId");
        return store.values().stream()
                .filter(c -> participantContextId.equals(c.getParticipantContextId()))
                .filter(c -> DidUrlConverter.compareDids(c.getHolderDid(), holderDid))
                .findFirst();
    }

    /**
     * Stores consent in its participant context.
     *
     * @param participantContextId the participant context ID
     * @param rec the consent to store
     * @throws IllegalArgumentException if the record belongs to a different participant
     */
    public void save(String participantContextId, ConsentRecord rec) {
        Objects.requireNonNull(participantContextId, "participantContextId");
        Objects.requireNonNull(rec, "rec");
        if (!participantContextId.equals(rec.getParticipantContextId())) {
            throw new IllegalArgumentException("Consent participant context does not match");
        }
        store.put(new ConsentKey(participantContextId, rec.getId()), rec);
    }

    /**
     * Checks whether a holder's consent is valid within one participant context.
     *
     * @param participantContextId the participant context ID
     * @param holderDid the holder DID
     * @return true if unexpired consent exists
     */
    public boolean isConsentValidFor(String participantContextId, String holderDid) {
        Optional<ConsentRecord> maybe = findByHolderDid(participantContextId, holderDid);
        if (maybe.isEmpty()) return false;
        ConsentRecord r = maybe.get();
        return !r.isExpired(Instant.now());
    }

    private record ConsentKey(String participantContextId, String id) {
    }
}

