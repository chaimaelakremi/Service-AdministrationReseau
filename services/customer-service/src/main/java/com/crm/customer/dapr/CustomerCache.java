package com.crm.customer.dapr;

import com.crm.customer.api.CustomerResponse;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/** Cache distribué (Redis via Dapr). Une panne du cache dégrade la latence, jamais la disponibilité. */
@Component
public class CustomerCache {

    private static final Logger log = LoggerFactory.getLogger(CustomerCache.class);

    private final DaprClient dapr;
    private final String store;
    private final int ttlSeconds;
    private final Counter hits;
    private final Counter misses;

    public CustomerCache(
            DaprClient dapr,
            MeterRegistry metrics,
            @Value("${crm.dapr.state-store}") String store,
            @Value("${crm.cache.ttl-seconds}") int ttlSeconds) {
        this.dapr = dapr;
        this.store = store;
        this.ttlSeconds = ttlSeconds;
        this.hits = metrics.counter("crm.cache.requests", "result", "hit");
        this.misses = metrics.counter("crm.cache.requests", "result", "miss");
    }

    public Optional<CustomerResponse> get(UUID id) {
        Optional<CustomerResponse> cached = Optional.empty();
        try {
            cached = dapr.getState(store, key(id), CustomerResponse.class);
        } catch (RestClientException e) {
            log.warn("Cache indisponible en lecture : {}", e.getMessage());
        }
        (cached.isPresent() ? hits : misses).increment();
        return cached;
    }

    public void put(CustomerResponse customer) {
        try {
            dapr.saveState(store, key(customer.id()), customer, ttlSeconds);
        } catch (RestClientException e) {
            log.warn("Cache indisponible en écriture : {}", e.getMessage());
        }
    }

    public void evict(UUID id) {
        try {
            dapr.deleteState(store, key(id));
        } catch (RestClientException e) {
            // Le TTL borne la durée pendant laquelle une valeur périmée peut être servie.
            log.warn("Éviction impossible pour {} : {}", id, e.getMessage());
        }
    }

    private static String key(UUID id) {
        return "customer-" + id;
    }
}
