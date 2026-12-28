package com.crm.opportunity.service;

import com.crm.opportunity.domain.Opportunity;
import com.crm.opportunity.domain.Stage;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Contrat publié sur Kafka. Il porte tout l'état utile : les consommateurs n'ont pas à rappeler l'API. */
public record OpportunityEventPayload(
        UUID id,
        String title,
        UUID customerId,
        String customerName,
        String customerEmail,
        String ownerName,
        String ownerEmail,
        BigDecimal amount,
        Stage stage,
        Stage previousStage,
        LocalDate expectedCloseDate,
        String lostReason,
        Instant createdAt,
        Instant closedAt) {

    static OpportunityEventPayload from(Opportunity o, Stage previousStage) {
        return new OpportunityEventPayload(
                o.getId(),
                o.getTitle(),
                o.getCustomerId(),
                o.getCustomerName(),
                o.getCustomerEmail(),
                o.getOwnerName(),
                o.getOwnerEmail(),
                o.getAmount(),
                o.getStage(),
                previousStage,
                o.getExpectedCloseDate(),
                o.getLostReason(),
                o.getCreatedAt(),
                o.getClosedAt());
    }
}
