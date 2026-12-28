package com.crm.customer.service;

import com.crm.customer.api.CustomerRequest;
import com.crm.customer.api.CustomerResponse;
import com.crm.customer.dapr.CustomerCache;
import com.crm.customer.domain.CustomerRepository;
import java.util.Locale;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

/** Cas d'usage clients : lectures via le cache distribué, écritures déléguées à {@link CustomerWriter}. */
@Service
public class CustomerService {

    private static final int MAX_PAGE_SIZE = 100;

    private final CustomerRepository customers;
    private final CustomerWriter writer;
    private final CustomerCache cache;

    public CustomerService(CustomerRepository customers, CustomerWriter writer, CustomerCache cache) {
        this.customers = customers;
        this.writer = writer;
        this.cache = cache;
    }

    public CustomerResponse get(UUID id) {
        return cache.get(id).orElseGet(() -> {
            CustomerResponse customer = customers.findById(id)
                    .map(CustomerResponse::from)
                    .orElseThrow(() -> new CustomerNotFoundException(id));
            cache.put(customer);
            return customer;
        });
    }

    public Page<CustomerResponse> search(String query, int page, int size) {
        PageRequest pageable = PageRequest.of(
                Math.max(page, 0),
                Math.min(Math.max(size, 1), MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        String pattern = "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
        return customers.search(pattern, pageable).map(CustomerResponse::from);
    }

    public CustomerResponse create(CustomerRequest request) {
        return writer.create(request);
    }

    public CustomerResponse update(UUID id, CustomerRequest request) {
        CustomerResponse updated = writer.update(id, request);
        // La transaction est validée ici : la prochaine lecture recharge la valeur à jour.
        cache.evict(id);
        return updated;
    }

    public void archive(UUID id) {
        writer.archive(id);
        cache.evict(id);
    }
}
