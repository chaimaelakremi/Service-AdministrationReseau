package com.crm.opportunity.api;

import com.crm.opportunity.domain.Stage;
import com.crm.opportunity.domain.StageChange;
import java.time.Instant;

public record StageChangeResponse(Stage from, Stage to, String comment, Instant changedAt) {

    public static StageChangeResponse from(StageChange change) {
        return new StageChangeResponse(
                change.getFromStage(), change.getToStage(), change.getComment(), change.getChangedAt());
    }
}
