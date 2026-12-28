package com.crm.opportunity.api;

import com.crm.opportunity.domain.Stage;
import com.crm.opportunity.service.OpportunityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/opportunities")
@Tag(name = "Opportunités", description = "Pipeline commercial")
public class OpportunityController {

    private final OpportunityService service;

    public OpportunityController(OpportunityService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(
            summary = "Ouvrir une opportunité",
            description = "Vérifie le client par un appel REST synchrone puis publie opportunity.created")
    public ResponseEntity<OpportunityResponse> create(@Valid @RequestBody CreateOpportunityRequest request) {
        OpportunityResponse created = service.create(request);
        return ResponseEntity.created(URI.create("/api/v1/opportunities/" + created.id())).body(created);
    }

    @GetMapping
    @Operation(summary = "Lister les opportunités", description = "Filtres combinables : étape et client")
    public PageResponse<OpportunityResponse> list(
            @RequestParam(name = "stage", required = false) Stage stage,
            @RequestParam(name = "customerId", required = false) UUID customerId,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return PageResponse.from(service.search(stage, customerId, page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Lire une opportunité")
    public OpportunityResponse get(@PathVariable("id") UUID id) {
        return service.get(id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Modifier une opportunité ouverte", description = "Publie opportunity.updated")
    public OpportunityResponse update(
            @PathVariable("id") UUID id, @Valid @RequestBody UpdateOpportunityRequest request) {
        return service.update(id, request);
    }

    @PatchMapping("/{id}/stage")
    @Operation(
            summary = "Changer d'étape",
            description = "Publie opportunity.stage_changed, opportunity.won ou opportunity.lost")
    public OpportunityResponse changeStage(
            @PathVariable("id") UUID id, @Valid @RequestBody ChangeStageRequest request) {
        return service.changeStage(id, request.stage(), request.comment());
    }

    @GetMapping("/{id}/history")
    @Operation(summary = "Historique des étapes")
    public List<StageChangeResponse> history(@PathVariable("id") UUID id) {
        return service.history(id);
    }
}
