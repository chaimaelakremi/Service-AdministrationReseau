package com.crm.opportunity.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI openApi(@Value("${crm.version}") String version) {
        return new OpenAPI().info(new Info()
                .title("CRM · API Opportunités")
                .description("Pipeline commercial : ouverture, étapes, affaires gagnées ou perdues.")
                .version(version));
    }
}
