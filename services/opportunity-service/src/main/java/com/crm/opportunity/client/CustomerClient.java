package com.crm.opportunity.client;

import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Appel REST synchrone vers le service clients. Le chiffrement mTLS, les reprises et le
 * disjoncteur sont assurés par Istio ; ce code ne porte que le délai maximal et les erreurs métier.
 */
@Component
public class CustomerClient {

    private final RestClient http;

    public CustomerClient(RestClient.Builder builder, @Value("${crm.customer-service.url}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1_000);
        factory.setReadTimeout(6_000);
        // Le builder de Spring Boot est instrumenté : il propage le contexte de trace.
        this.http = builder.baseUrl(baseUrl).requestFactory(factory).build();
    }

    public Optional<CustomerSummary> find(UUID customerId) {
        try {
            return Optional.ofNullable(http.get()
                    .uri("/api/v1/customers/{id}", customerId)
                    .retrieve()
                    .body(CustomerSummary.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            throw new CustomerServiceUnavailableException(e);
        }
    }
}
