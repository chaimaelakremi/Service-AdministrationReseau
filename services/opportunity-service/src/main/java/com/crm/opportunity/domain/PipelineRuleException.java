package com.crm.opportunity.domain;

/** Violation d'une règle métier du pipeline (réponse HTTP 422). */
public class PipelineRuleException extends RuntimeException {

    public PipelineRuleException(String message) {
        super(message);
    }
}
