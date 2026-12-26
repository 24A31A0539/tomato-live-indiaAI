package com.tomatolive.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Configures Springdoc OpenAPI 3 documentation served at /docs.
 */
@Configuration
public class OpenApiConfig {

    public static final String BEARER_SCHEME_NAME = "bearerAuth";

    @Value("${server.port:8080}")
    private int serverPort;

    @Bean
    public OpenAPI tomatoLiveOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Tomato Live API")
                        .version("0.2.0")
                        .description("Food delivery platform API built with Spring Boot 3, PostgreSQL, Redis, Flyway, JWT Auth, and NGINX.")
                        .contact(new Contact().name("Tomato Live Team")))
                .servers(List.of(
                        new Server().url("/").description("Current host (NGINX / proxy)"),
                        new Server().url("http://localhost:" + serverPort).description("Local API server")
                ))
                .components(new Components()
                        .addSecuritySchemes(BEARER_SCHEME_NAME, new SecurityScheme()
                                .name(BEARER_SCHEME_NAME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Paste the JWT returned by /api/auth/login or /api/eval/actors.")));
    }
}
