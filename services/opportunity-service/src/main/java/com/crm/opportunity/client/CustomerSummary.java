package com.crm.opportunity.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;

/** Sous-ensemble du contrat du service clients réellement utilisé ici. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CustomerSummary(UUID id, String name, String email, String status) {

    public boolean isActive() {
        return "ACTIVE".equals(status);
    }
}
