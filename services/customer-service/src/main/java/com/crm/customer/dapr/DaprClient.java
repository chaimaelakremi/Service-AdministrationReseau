package com.crm.customer.dapr;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Accès au sidecar Dapr par son API HTTP locale. Le service ne connaît ni Kafka ni Redis :
 * il ne connaît que des noms de composants, configurés au déploiement.
 */
@Component
public class DaprClient {

    private final RestClient http;

    public DaprClient(@Value("${crm.dapr.url}") String daprUrl, ObjectMapper json) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1_000);
        factory.setReadTimeout(5_000);
        // Client volontairement non instrumenté : l'en-tête traceparent est fourni explicitement.
        // L'ObjectMapper de Spring écrit les dates en ISO 8601 ; un nombre serait arrondi par Dapr.
        this.http = RestClient.builder()
                .baseUrl(daprUrl)
                .requestFactory(factory)
                .messageConverters(converters -> converters.stream()
                        .filter(MappingJackson2HttpMessageConverter.class::isInstance)
                        .map(MappingJackson2HttpMessageConverter.class::cast)
                        .forEach(converter -> converter.setObjectMapper(json)))
                .build();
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

    public <T> Optional<T> getState(String store, String key, Class<T> type) {
        return Optional.ofNullable(
                http.get().uri("/v1.0/state/{store}/{key}", store, key).retrieve().body(type));
    }

    public void saveState(String store, String key, Object value, int ttlSeconds) {
        Map<String, Object> entry = Map.of(
                "key", key,
                "value", value,
                "metadata", Map.of("ttlInSeconds", String.valueOf(ttlSeconds)));
        http.post()
                .uri("/v1.0/state/{store}", store)
                .contentType(MediaType.APPLICATION_JSON)
                .body(List.of(entry))
                .retrieve()
                .toBodilessEntity();
    }

    public void deleteState(String store, String key) {
        http.delete().uri("/v1.0/state/{store}/{key}", store, key).retrieve().toBodilessEntity();
    }
}
