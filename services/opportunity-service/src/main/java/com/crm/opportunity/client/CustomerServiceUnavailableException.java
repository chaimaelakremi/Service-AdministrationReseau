package com.crm.opportunity.client;

public class CustomerServiceUnavailableException extends RuntimeException {

    public CustomerServiceUnavailableException(Throwable cause) {
        super("Le service clients ne répond pas ; réessayez dans un instant", cause);
    }
}
