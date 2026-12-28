package com.crm.customer.service;

import java.util.UUID;

public class CustomerNotFoundException extends RuntimeException {

    public CustomerNotFoundException(UUID id) {
        super("Client introuvable : " + id);
    }
}
