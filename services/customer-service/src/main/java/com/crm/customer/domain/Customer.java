package com.crm.customer.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "customers")
public class Customer {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true)
    private String email;

    private String phone;

    private String company;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Segment segment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CustomerStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Verrou optimiste ; sert aussi de numéro de version dans les événements publiés. */
    @Version
    private Long version;

    protected Customer() {
        // requis par JPA
    }

    public static Customer create(String name, String email, String phone, String company, Segment segment) {
        Customer customer = new Customer();
        customer.id = UUID.randomUUID();
        customer.status = CustomerStatus.ACTIVE;
        customer.createdAt = Instant.now();
        customer.apply(name, email, phone, company, segment);
        return customer;
    }

    public void apply(String name, String email, String phone, String company, Segment segment) {
        this.name = name.trim();
        this.email = normalizeEmail(email);
        this.phone = phone;
        this.company = company;
        this.segment = segment == null ? Segment.SMB : segment;
        this.updatedAt = Instant.now();
    }

    /** L'archivage remplace la suppression : l'historique commercial reste cohérent. */
    public boolean archive() {
        if (status == CustomerStatus.ARCHIVED) {
            return false;
        }
        status = CustomerStatus.ARCHIVED;
        updatedAt = Instant.now();
        return true;
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public String getPhone() {
        return phone;
    }

    public String getCompany() {
        return company;
    }

    public Segment getSegment() {
        return segment;
    }

    public CustomerStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }
}
