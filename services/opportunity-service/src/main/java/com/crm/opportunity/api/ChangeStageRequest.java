package com.crm.opportunity.api;

import com.crm.opportunity.domain.Stage;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ChangeStageRequest(@NotNull Stage stage, @Size(max = 500) String comment) {
}
