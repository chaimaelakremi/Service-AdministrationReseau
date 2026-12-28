package com.crm.opportunity.service;

import com.crm.opportunity.api.CreateOpportunityRequest;
import com.crm.opportunity.api.OpportunityResponse;
import com.crm.opportunity.api.StageChangeResponse;
import com.crm.opportunity.api.UpdateOpportunityRequest;
import com.crm.opportunity.client.CustomerClient;
import com.crm.opportunity.client.CustomerSummary;
import com.crm.opportunity.domain.Opportunity;
import com.crm.opportunity.domain.OpportunityRepository;
import com.crm.opportunity.domain.PipelineRuleException;
import com.crm.opportunity.domain.Stage;
import com.crm.opportunity.domain.StageChangeRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

@Service
public class OpportunityService {

    private static final int MAX_PAGE_SIZE = 200;

    private final OpportunityRepository opportunities;
    private final StageChangeRepository history;
    private final OpportunityWriter writer;
    private final CustomerClient customers;
    private final ForecastPolicy forecasts;

    public OpportunityService(
            OpportunityRepository opportunities,
            StageChangeRepository history,
            OpportunityWriter writer,
            CustomerClient customers,
            ForecastPolicy forecasts) {
        this.opportunities = opportunities;
        this.history = history;
        this.writer = writer;
        this.customers = customers;
        this.forecasts = forecasts;
    }

    public OpportunityResponse create(CreateOpportunityRequest request) {
        // Appel réseau fait hors transaction, pour ne pas immobiliser une connexion à la base.
        CustomerSummary customer = customers.find(request.customerId())
                .filter(CustomerSummary::isActive)
                .orElseThrow(() -> new PipelineRuleException(
                        "Client inexistant ou archivé : " + request.customerId()));
        return toResponse(writer.create(request, customer));
    }

    public OpportunityResponse get(UUID id) {
        return toResponse(find(id));
    }

    public OpportunityResponse update(UUID id, UpdateOpportunityRequest request) {
        return toResponse(writer.update(id, request));
    }

    public OpportunityResponse changeStage(UUID id, Stage target, String comment) {
        return toResponse(writer.changeStage(id, target, comment));
    }

    public List<StageChangeResponse> history(UUID id) {
        find(id);
        return history.findByOpportunityIdOrderByIdAsc(id).stream().map(StageChangeResponse::from).toList();
    }

    public Page<OpportunityResponse> search(Stage stage, UUID customerId, int page, int size) {
        Specification<Opportunity> filter = (root, query, cb) -> {
            var predicate = cb.conjunction();
            if (stage != null) {
                predicate = cb.and(predicate, cb.equal(root.get("stage"), stage));
            }
            if (customerId != null) {
                predicate = cb.and(predicate, cb.equal(root.get("customerId"), customerId));
            }
            return predicate;
        };
        PageRequest pageable = PageRequest.of(
                Math.max(page, 0),
                Math.min(Math.max(size, 1), MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "updatedAt"));
        return opportunities.findAll(filter, pageable).map(this::toResponse);
    }

    private Opportunity find(UUID id) {
        return opportunities.findById(id).orElseThrow(() -> new OpportunityNotFoundException(id));
    }

    private OpportunityResponse toResponse(Opportunity opportunity) {
        return OpportunityResponse.from(opportunity, forecasts.forecastFor(opportunity));
    }
}
