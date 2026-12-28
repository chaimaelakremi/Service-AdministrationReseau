package com.crm.opportunity.service;

import com.crm.opportunity.api.CreateOpportunityRequest;
import com.crm.opportunity.api.UpdateOpportunityRequest;
import com.crm.opportunity.client.CustomerSummary;
import com.crm.opportunity.domain.Opportunity;
import com.crm.opportunity.domain.OpportunityRepository;
import com.crm.opportunity.domain.Stage;
import com.crm.opportunity.domain.StageChange;
import com.crm.opportunity.domain.StageChangeRepository;
import com.crm.opportunity.outbox.OutboxWriter;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Écritures transactionnelles : opportunité, historique et événement sont validés ensemble. */
@Component
public class OpportunityWriter {

    private final OpportunityRepository opportunities;
    private final StageChangeRepository history;
    private final OutboxWriter outbox;

    public OpportunityWriter(
            OpportunityRepository opportunities, StageChangeRepository history, OutboxWriter outbox) {
        this.opportunities = opportunities;
        this.history = history;
        this.outbox = outbox;
    }

    @Transactional
    public Opportunity create(CreateOpportunityRequest request, CustomerSummary customer) {
        Opportunity opportunity = Opportunity.open(
                request.title(),
                customer.id(),
                customer.name(),
                customer.email(),
                request.ownerName(),
                request.ownerEmail(),
                request.amount(),
                request.expectedCloseDate());
        Opportunity saved = saveAndRecord(opportunity, "opportunity.created", null);
        history.save(new StageChange(saved.getId(), null, saved.getStage(), null));
        return saved;
    }

    @Transactional
    public Opportunity update(UUID id, UpdateOpportunityRequest request) {
        Opportunity opportunity = find(id);
        opportunity.edit(
                request.title(),
                request.ownerName(),
                request.ownerEmail(),
                request.amount(),
                request.expectedCloseDate());
        return saveAndRecord(opportunity, "opportunity.updated", null);
    }

    @Transactional
    public Opportunity changeStage(UUID id, Stage target, String comment) {
        Opportunity opportunity = find(id);
        Stage previous = opportunity.getStage();
        opportunity.moveTo(target, comment);
        history.save(new StageChange(id, previous, target, comment));
        return saveAndRecord(opportunity, eventTypeFor(target), previous);
    }

    private Opportunity find(UUID id) {
        return opportunities.findById(id).orElseThrow(() -> new OpportunityNotFoundException(id));
    }

    private Opportunity saveAndRecord(Opportunity opportunity, String eventType, Stage previousStage) {
        // Le flush fixe le numéro de version avant de l'inscrire dans l'événement.
        Opportunity saved = opportunities.saveAndFlush(opportunity);
        long version = saved.getVersion() == null ? 0 : saved.getVersion();
        outbox.append(eventType, saved.getId(), version, OpportunityEventPayload.from(saved, previousStage));
        return saved;
    }

    private static String eventTypeFor(Stage target) {
        return switch (target) {
            case WON -> "opportunity.won";
            case LOST -> "opportunity.lost";
            default -> "opportunity.stage_changed";
        };
    }
}
