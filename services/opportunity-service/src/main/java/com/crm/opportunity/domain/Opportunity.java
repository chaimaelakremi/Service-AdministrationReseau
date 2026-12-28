package com.crm.opportunity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "opportunities")
public class Opportunity {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String title;

    /** Référence vers le service clients : un identifiant, jamais une clé étrangère. */
    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    /** Copies prises à la création, pour ne pas dépendre du service clients en lecture. */
    @Column(name = "customer_name", nullable = false)
    private String customerName;

    @Column(name = "customer_email", nullable = false)
    private String customerEmail;

    @Column(name = "owner_name", nullable = false)
    private String ownerName;

    @Column(name = "owner_email", nullable = false)
    private String ownerEmail;

    @Column(nullable = false)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Stage stage;

    @Column(name = "expected_close_date")
    private LocalDate expectedCloseDate;

    @Column(name = "lost_reason")
    private String lostReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Version
    private Long version;

    protected Opportunity() {
        // requis par JPA
    }

    public static Opportunity open(
            String title,
            UUID customerId,
            String customerName,
            String customerEmail,
            String ownerName,
            String ownerEmail,
            BigDecimal amount,
            LocalDate expectedCloseDate) {
        Opportunity opportunity = new Opportunity();
        opportunity.id = UUID.randomUUID();
        opportunity.customerId = customerId;
        opportunity.customerName = customerName;
        opportunity.customerEmail = customerEmail;
        opportunity.stage = Stage.PROSPECTING;
        opportunity.createdAt = Instant.now();
        opportunity.applyDetails(title, ownerName, ownerEmail, amount, expectedCloseDate);
        return opportunity;
    }

    public void edit(
            String title, String ownerName, String ownerEmail, BigDecimal amount, LocalDate expectedCloseDate) {
        if (stage.isClosed()) {
            throw new PipelineRuleException("Une opportunité close (" + stage + ") n'est plus modifiable");
        }
        applyDetails(title, ownerName, ownerEmail, amount, expectedCloseDate);
    }

    public void moveTo(Stage target, String reason) {
        if (!stage.canMoveTo(target)) {
            throw new PipelineRuleException("Passage de " + stage + " à " + target + " interdit");
        }
        if (target == Stage.LOST) {
            if (reason == null || reason.isBlank()) {
                throw new PipelineRuleException("Un motif est obligatoire pour une opportunité perdue");
            }
            lostReason = reason.trim();
        }
        stage = target;
        updatedAt = Instant.now();
        if (target.isClosed()) {
            closedAt = updatedAt;
        }
    }

    private void applyDetails(
            String title, String ownerName, String ownerEmail, BigDecimal amount, LocalDate expectedCloseDate) {
        this.title = title.trim();
        this.ownerName = ownerName.trim();
        this.ownerEmail = ownerEmail.trim().toLowerCase(Locale.ROOT);
        this.amount = amount;
        this.expectedCloseDate = expectedCloseDate;
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public String getCustomerName() {
        return customerName;
    }

    public String getCustomerEmail() {
        return customerEmail;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public String getOwnerEmail() {
        return ownerEmail;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public Stage getStage() {
        return stage;
    }

    public LocalDate getExpectedCloseDate() {
        return expectedCloseDate;
    }

    public String getLostReason() {
        return lostReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public Long getVersion() {
        return version;
    }
}
