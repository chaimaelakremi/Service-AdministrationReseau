package com.crm.customer.service;

import com.crm.customer.api.CustomerRequest;
import com.crm.customer.api.CustomerResponse;
import com.crm.customer.domain.Customer;
import com.crm.customer.domain.CustomerRepository;
import com.crm.customer.outbox.OutboxWriter;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Écritures transactionnelles : l'état métier et l'événement sont validés ensemble, ou pas du tout. */
@Component
public class CustomerWriter {

    private final CustomerRepository customers;
    private final OutboxWriter outbox;

    public CustomerWriter(CustomerRepository customers, OutboxWriter outbox) {
        this.customers = customers;
        this.outbox = outbox;
    }

    @Transactional
    public CustomerResponse create(CustomerRequest request) {
        String email = Customer.normalizeEmail(request.email());
        if (customers.existsByEmail(email)) {
            throw new DuplicateEmailException(email);
        }
        Customer customer = Customer.create(
                request.name(), email, request.phone(), request.company(), request.segment());
        return saveAndRecord(customer, "customer.created");
    }

    @Transactional
    public CustomerResponse update(UUID id, CustomerRequest request) {
        Customer customer = find(id);
        String email = Customer.normalizeEmail(request.email());
        if (customers.existsByEmailAndIdNot(email, id)) {
            throw new DuplicateEmailException(email);
        }
        customer.apply(request.name(), email, request.phone(), request.company(), request.segment());
        return saveAndRecord(customer, "customer.updated");
    }

    @Transactional
    public void archive(UUID id) {
        Customer customer = find(id);
        if (customer.archive()) {
            saveAndRecord(customer, "customer.archived");
        }
    }

    private Customer find(UUID id) {
        return customers.findById(id).orElseThrow(() -> new CustomerNotFoundException(id));
    }

    private CustomerResponse saveAndRecord(Customer customer, String eventType) {
        // Le flush fixe le numéro de version avant de l'inscrire dans l'événement.
        CustomerResponse snapshot = CustomerResponse.from(customers.saveAndFlush(customer));
        outbox.append(eventType, snapshot.id(), snapshot.version(), snapshot);
        return snapshot;
    }
}
