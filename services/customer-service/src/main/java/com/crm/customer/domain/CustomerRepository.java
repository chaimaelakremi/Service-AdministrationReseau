package com.crm.customer.domain;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    boolean existsByEmail(String email);

    boolean existsByEmailAndIdNot(String email, UUID id);

    /** {@code pattern} est déjà en minuscules et entouré de '%'. */
    @Query("""
            select c from Customer c
            where lower(c.name) like :pattern
               or c.email like :pattern
               or lower(coalesce(c.company, '')) like :pattern
            """)
    Page<Customer> search(@Param("pattern") String pattern, Pageable pageable);
}
