package com.crm.opportunity.domain;

/** Étapes du pipeline. La probabilité est celle du modèle de prévision pondérée. */
public enum Stage {
    PROSPECTING(10),
    QUALIFICATION(25),
    PROPOSAL(50),
    NEGOTIATION(75),
    WON(100),
    LOST(0);

    private final int probability;

    Stage(int probability) {
        this.probability = probability;
    }

    public int probability() {
        return probability;
    }

    public boolean isClosed() {
        return this == WON || this == LOST;
    }

    /**
     * Règles : une affaire close ne bouge plus ; une affaire ouverte peut avancer, reculer
     * ou être perdue à tout moment ; elle ne se gagne qu'après la négociation.
     */
    public boolean canMoveTo(Stage target) {
        if (isClosed() || target == this) {
            return false;
        }
        return target != WON || this == NEGOTIATION;
    }
}
