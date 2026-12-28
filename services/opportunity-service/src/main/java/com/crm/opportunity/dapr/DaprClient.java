package com.crm.opportunity.dapr;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Publication d'événements par l'API HTTP locale du sidecar Dapr. */
@Component
public class DaprClient {

    private final RestClient http;

    public DaprClient(@Value("${crm.dapr.url}") String daprUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1_000);
        factory.setReadTimeout(5_000);
        // Client volontairement non instrumenté : l'en-tête traceparent est fourni explicitement.
        this.http = RestClient.builder().baseUrl(daprUrl).requestFactory(factory).build();
    }

    public void publish(String pubsub, String topic, String partitionKey, String json, String traceparent) {
        RestClient.RequestBodySpec request = http.post()
                .uri("/v1.0/publish/{pubsub}/{topic}?metadata.partitionKey={key}", pubsub, topic, partitionKey)
                .contentType(MediaType.APPLICATION_JSON);
        if (traceparent != null) {
            request.header("traceparent", traceparent);
        }
        request.body(json).retrieve().toBodilessEntity();
    }
}
