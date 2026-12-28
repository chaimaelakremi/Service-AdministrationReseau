package com.crm.customer.api;

import com.crm.customer.domain.Customer;
import com.crm.customer.domain.CustomerStatus;
import com.crm.customer.domain.Segment;
import java.time.Instant;
import java.util.UUID;

public record CustomerResponse(
        UUID id,
        String name,
        String email,
        String phone,
        String company,
        Segment segment,
        CustomerStatus status,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static CustomerResponse from(Customer c) {
        return new CustomerResponse(
                c.getId(),
                c.getName(),
                c.getEmail(),
                c.getPhone(),
                c.getCompany(),
                c.getSegment(),
                c.getStatus(),
                c.getCreatedAt(),
                c.getUpdatedAt(),
                c.getVersion() == null ? 0 : c.getVersion());
    }
}
