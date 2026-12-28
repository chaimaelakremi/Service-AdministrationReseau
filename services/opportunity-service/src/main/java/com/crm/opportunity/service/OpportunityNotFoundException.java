package com.crm.opportunity.service;

import java.util.UUID;

public class OpportunityNotFoundException extends RuntimeException {

    public OpportunityNotFoundException(UUID id) {
        super("Opportunité introuvable : " + id);
    }
}
