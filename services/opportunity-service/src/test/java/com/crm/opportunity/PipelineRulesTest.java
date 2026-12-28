package com.crm.opportunity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.crm.opportunity.domain.Opportunity;
import com.crm.opportunity.domain.PipelineRuleException;
import com.crm.opportunity.domain.Stage;
import com.crm.opportunity.service.ForecastPolicy;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PipelineRulesTest {

    private static Opportunity opportunity() {
        return Opportunity.open("Migration cloud", UUID.randomUUID(), "Atlas", "contact@atlas.ma",
                "Sara", "sara@crm.local", new BigDecimal("80000.00"), null);
    }

    @Test
    void winningRequiresNegotiation() {
        assertThat(Stage.PROPOSAL.canMoveTo(Stage.WON)).isFalse();
        assertThat(Stage.NEGOTIATION.canMoveTo(Stage.WON)).isTrue();
    }

    @Test
    void closedOpportunityIsFinal() {
        for (Stage target : Stage.values()) {
            assertThat(Stage.WON.canMoveTo(target)).isFalse();
            assertThat(Stage.LOST.canMoveTo(target)).isFalse();
        }
    }

    @Test
    void losingRequiresAReason() {
        Opportunity opportunity = opportunity();

        assertThatThrownBy(() -> opportunity.moveTo(Stage.LOST, " ")).isInstanceOf(PipelineRuleException.class);
        assertThat(opportunity.getStage()).isEqualTo(Stage.PROSPECTING);

        opportunity.moveTo(Stage.LOST, "Budget gelé");
        assertThat(opportunity.getClosedAt()).isNotNull();
        assertThat(opportunity.getLostReason()).isEqualTo("Budget gelé");
    }

    @Test
    void forecastExistsOnlyFromVersionTwo() {
        Opportunity opportunity = opportunity();
        opportunity.moveTo(Stage.PROPOSAL, null);

        assertThat(new ForecastPolicy("1.0.0").forecastFor(opportunity)).isNull();
        assertThat(new ForecastPolicy("dev").forecastFor(opportunity)).isNull();
        assertThat(new ForecastPolicy("2.0.0").forecastFor(opportunity).weightedAmount())
                .isEqualByComparingTo("40000");
    }
}
