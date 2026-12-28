package com.crm.opportunity.service;

import com.crm.opportunity.api.OpportunityResponse.Forecast;
import com.crm.opportunity.domain.Opportunity;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Prévision pondérée, activée par le numéro de version embarqué dans l'image (2.x et plus).
 * C'est l'unique différence fonctionnelle entre la version stable et le canary.
 */
@Component
public class ForecastPolicy {

    private final boolean enabled;

    public ForecastPolicy(@Value("${crm.version}") String version) {
        this.enabled = majorOf(version) >= 2;
    }

    /** Renvoie {@code null} en v1 : le champ est alors absent du JSON. */
    public Forecast forecastFor(Opportunity opportunity) {
        if (!enabled) {
            return null;
        }
        int probability = opportunity.getStage().probability();
        BigDecimal weighted = opportunity.getAmount()
                .multiply(BigDecimal.valueOf(probability))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return new Forecast(probability, weighted);
    }

    private static int majorOf(String version) {
        try {
            return Integer.parseInt(version.split("\\.")[0]);
        } catch (NumberFormatException e) {
            return 1;
        }
    }
}
