package com.crm.opportunity.api;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

public record UpdateOpportunityRequest(
        @NotBlank @Size(max = 200) String title,
        @NotBlank @Size(max = 120) String ownerName,
        @NotBlank @Email @Size(max = 254) String ownerEmail,
        @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
        LocalDate expectedCloseDate) {
}
