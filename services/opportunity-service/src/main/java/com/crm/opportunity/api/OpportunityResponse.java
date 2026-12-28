package com.crm.opportunity.api;

import com.crm.opportunity.domain.Opportunity;
import com.crm.opportunity.domain.Stage;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** {@code forecast} n'est présent qu'à partir de la v2 : c'est la nouveauté livrée en canary. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OpportunityResponse(
        UUID id,
        String title,
        UUID customerId,
        String customerName,
        String customerEmail,
        String ownerName,
        String ownerEmail,
        BigDecimal amount,
        Stage stage,
        LocalDate expectedCloseDate,
        String lostReason,
        Instant createdAt,
        Instant updatedAt,
        Instant closedAt,
        long version,
        Forecast forecast) {

    /** Prévision : montant pondéré par la probabilité de l'étape. */
    public record Forecast(int probability, BigDecimal weightedAmount) {
    }

    public static OpportunityResponse from(Opportunity o, Forecast forecast) {
        return new OpportunityResponse(
                o.getId(),
                o.getTitle(),
                o.getCustomerId(),
                o.getCustomerName(),
                o.getCustomerEmail(),
                o.getOwnerName(),
                o.getOwnerEmail(),
                o.getAmount(),
                o.getStage(),
                o.getExpectedCloseDate(),
                o.getLostReason(),
                o.getCreatedAt(),
                o.getUpdatedAt(),
                o.getClosedAt(),
                o.getVersion() == null ? 0 : o.getVersion(),
                forecast);
    }
}
