package com.dreamscape.dreamplay.stream;

import java.util.Objects;
import java.util.Optional;

/**
 * In-memory {@link SyncEngine.Transport} for local tests and staging.
 * Holds only the encrypted envelope JSON, exactly like a real transport.
 * Not a network client and not persistence.
 */
public final class InMemorySyncTransport implements SyncEngine.Transport {

    private String envelopeJson;
    private int storeCount;

    @Override public synchronized Optional<String> fetchEnvelopeJson() {
        return Optional.ofNullable(envelopeJson);
    }

    @Override public synchronized void storeEnvelopeJson(String json) {
        envelopeJson = Objects.requireNonNull(json, "envelopeJson");
        storeCount++;
    }

    public synchronized int storeCount() { return storeCount; }
}
