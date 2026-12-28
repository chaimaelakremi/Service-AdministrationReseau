package com.crm.opportunity.outbox;

import com.crm.opportunity.dapr.DaprClient;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;

/**
 * Relais de l'outbox vers le pub/sub Dapr. Livraison « au moins une fois » :
 * les consommateurs dédoublonnent grâce à eventId.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int BATCH_SIZE = 50;
    private static final Duration RETENTION = Duration.ofDays(7);

    private final OutboxRepository outbox;
    private final DaprClient dapr;
    private final String pubsub;
    private final String topic;

    public OutboxPublisher(
            OutboxRepository outbox,
            DaprClient dapr,
            MeterRegistry metrics,
            @Value("${crm.dapr.pubsub}") String pubsub,
            @Value("${crm.dapr.topic}") String topic) {
        this.outbox = outbox;
        this.dapr = dapr;
        this.pubsub = pubsub;
        this.topic = topic;
        Gauge.builder("crm.outbox.pending", outbox, OutboxRepository::countByPublishedAtIsNull)
                .description("Événements en attente de publication")
                .register(metrics);
    }

    @Scheduled(fixedDelayString = "${crm.outbox.poll-interval-ms}")
    @Transactional
    public void publishPending() {
        List<OutboxEvent> batch = outbox.lockPending(BATCH_SIZE);
        for (OutboxEvent event : batch) {
            try {
                dapr.publish(
                        pubsub, topic, event.getAggregateId().toString(), event.getPayload(), event.getTraceparent());
                event.markPublished();
            } catch (RestClientException e) {
                // On s'arrête au premier échec pour conserver l'ordre ; reprise au prochain passage.
                log.warn("Publication différée de {} (outbox {}) : {}",
                        event.getEventType(), event.getId(), e.getMessage());
                return;
            }
        }
    }

    @Scheduled(cron = "0 0 3 * * *")
    @Transactional
    public void purge() {
        int deleted = outbox.deletePublishedBefore(Instant.now().minus(RETENTION));
        log.info("Outbox purgée : {} événements supprimés", deleted);
    }
}
