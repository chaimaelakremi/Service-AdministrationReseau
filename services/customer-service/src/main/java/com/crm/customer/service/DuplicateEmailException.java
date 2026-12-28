package com.crm.customer.service;

public class DuplicateEmailException extends RuntimeException {

    public DuplicateEmailException(String email) {
        super("Un client utilise déjà l'adresse " + email);
    }
}
