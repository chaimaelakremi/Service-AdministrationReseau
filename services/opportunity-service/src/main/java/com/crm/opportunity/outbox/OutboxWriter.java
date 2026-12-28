package com.crm.opportunity.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Ajoute un événement à l'outbox. À appeler dans la transaction qui modifie la donnée métier. */
@Component
public class OutboxWriter {

    /** Enveloppe commune à tous les événements métier du CRM (voir docs/evenements.md). */
    public record EventEnvelope(
            UUID eventId, String eventType, UUID aggregateId, long version, Instant occurredAt, Object payload) {
    }

    private final OutboxRepository outbox;
    private final ObjectMapper json;
    private final Tracer tracer;

    public OutboxWriter(OutboxRepository outbox, ObjectMapper json, Tracer tracer) {
        this.outbox = outbox;
        this.json = json;
        this.tracer = tracer;
    }

    public void append(String eventType, UUID aggregateId, long version, Object payload) {
        EventEnvelope envelope = new EventEnvelope(
                UUID.randomUUID(), eventType, aggregateId, version, Instant.now(), payload);
        try {
            outbox.save(new OutboxEvent(
                    aggregateId, eventType, json.writeValueAsString(envelope), currentTraceparent()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Événement non sérialisable : " + eventType, e);
        }
    }

    /** Contexte W3C de la requête en cours, pour que la trace se poursuive chez les consommateurs. */
    private String currentTraceparent() {
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        TraceContext context = span.context();
        String flags = Boolean.TRUE.equals(context.sampled()) ? "01" : "00";
        return "00-" + context.traceId() + "-" + context.spanId() + "-" + flags;
    }
}
