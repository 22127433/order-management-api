package com.example.ordermanagement.config;

import com.example.ordermanagement.common.ApiError;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.tags.Tag;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springdoc.core.customizers.OpenApiCustomizer;

@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {
    @Bean
    OpenApiCustomizer correlationDocumentation() {
        return api -> {
            api.getComponents().getResponses().values().forEach(this::addCorrelationHeader);
            api.getPaths().forEach((route,path) -> path.readOperationsMap().forEach((method,operation) -> {
                if(operation.getSummary()==null || operation.getSummary().isBlank()) {
                    operation.setSummary(method.name()+" "+route);
                }
                operation.getResponses().putIfAbsent("400",new ApiResponse().$ref("#/components/responses/BadRequest"));
                operation.getResponses().putIfAbsent("500",new ApiResponse().$ref("#/components/responses/InternalError"));
                boolean publicRead=method==io.swagger.v3.oas.models.PathItem.HttpMethod.GET &&
                        (route.equals("/api/categories") || route.startsWith("/api/catalog/") || route.equals("/api/shop-config"));
                if(publicRead) {operation.setSecurity(List.of());}
                boolean protectedOperation=!publicRead&&!route.startsWith("/api/auth/")&&!(route.equals("/api/products")&&method==io.swagger.v3.oas.models.PathItem.HttpMethod.GET)
                        &&!(route.equals("/api/products/{id}")&&method==io.swagger.v3.oas.models.PathItem.HttpMethod.GET);
                if(protectedOperation){
                    operation.getResponses().putIfAbsent("401",new ApiResponse().$ref("#/components/responses/Unauthorized"));
                    operation.getResponses().putIfAbsent("403",new ApiResponse().$ref("#/components/responses/Forbidden"));
                }
                if(route.startsWith("/api/admin/")) {
                    if(operation.getDescription()==null) {operation.setDescription("ADMIN only. Filtering and aggregation run in PostgreSQL where applicable.");}
                    operation.getResponses().putIfAbsent("401",new ApiResponse().$ref("#/components/responses/Unauthorized"));
                    operation.getResponses().putIfAbsent("403",new ApiResponse().$ref("#/components/responses/Forbidden"));
                }
                if(route.equals("/api/checkout")) {
                    for(String code:List.of("200","201")) {operation.getResponses().put(code,new ApiResponse()
                        .description(code.equals("201")?"Created with shipping/COD snapshot":"Original checkout replay")
                        .content(new Content().addMediaType("application/json",new MediaType().schema(new Schema<>().$ref("#/components/schemas/Fulfillment")))));}
                    operation.getResponses().put("409",new ApiResponse().$ref("#/components/responses/Conflict"));
                }
                if(route.equals("/api/auth/refresh")) {
                    operation.getResponses().put("200",new ApiResponse().description("Rotated refresh cookie and access token")
                        .content(new Content().addMediaType("application/json",new MediaType().schema(new Schema<>().$ref("#/components/schemas/TokenResponse")))));
                    operation.getResponses().put("401",new ApiResponse().$ref("#/components/responses/Unauthorized"));
                }
                if(List.of("/api/auth/web/login","/api/auth/refresh","/api/auth/logout").contains(route)){
                    operation.addParametersItem(new Parameter().in("header").name("X-XSRF-TOKEN").required(true)
                        .description("First GET /api/auth/csrf; copy its XSRF-TOKEN cookie value into this header. REFRESH_TOKEN stays HttpOnly.").schema(new StringSchema()));
                    operation.getResponses().putIfAbsent("403",new ApiResponse().$ref("#/components/responses/Forbidden"));
                }
                operation.addParametersItem(new Parameter()
                        .in("header").name("X-Correlation-ID").required(false)
                        .description("Optional canonical UUID for request diagnostics, independent of Idempotency-Key. "
                                + "Absent, invalid or multiple values are replaced with a generated UUID. Returned on responses.")
                        .schema(new StringSchema().format("uuid")));
                operation.getResponses().values().stream().filter(response -> response.get$ref() == null)
                        .forEach(this::addCorrelationHeader);
            }));
        };
    }

    private void addCorrelationHeader(ApiResponse response) {
        response.addHeaderObject("X-Correlation-ID", new Header()
                .description("Request diagnostic UUID; use it to find server logs. Not an authentication or idempotency key.")
                .schema(new StringSchema().format("uuid")));
    }

    @Bean
    OpenAPI orderManagementOpenApi() {
        OpenAPI api = new OpenAPI()
                .info(new Info().title("Order Management API").version("1.0.0")
                        .description("Product catalog, order lifecycle, and transactional inventory. "
                                + "Register/login for a Bearer JWT. CUSTOMER reads only its own orders; ADMIN manages catalog/inventory/lifecycle. "
                                + "Prices and totals are calculated by the server. "
                                + "Use a client-generated Idempotency-Key when retrying order creation. "
                                + "Demo instructions: README.md and scripts/demo.ps1 in the repository."))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .tags(List.of(new Tag().name("Authentication").description("Customer registration and stateless JWT login"),
                        new Tag().name("Products").description("Public catalog reads; ADMIN writes"),
                        new Tag().name("Orders").description("Creation, idempotent retries, lifecycle actions, and ownership-scoped status history"),
                        new Tag().name("Inventory").description("Manual restock, signed stock adjustments, and immutable inventory movement history"),
                        new Tag().name("Admin Reports").description("ADMIN order-value and inventory aggregates; no payment revenue reporting")))
                .components(new Components()
                        .addSecuritySchemes("bearerAuth", new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("bearer").bearerFormat("JWT").description("Paste only the access token returned by login"))
                        .addResponses("Unauthorized", error("Missing, invalid, expired token or invalid credentials", 401,
                                "Authentication is required or bearer token is invalid", List.of()))
                        .addResponses("Forbidden", error("Valid authentication but insufficient permission", 403,
                                "Access denied", List.of()))
                        .addResponses("BadRequest", error("Invalid input, JSON, header, or query parameters", 400,
                                "Request validation failed", List.of(Map.of("field", "items[0].quantity",
                                        "message", "must be greater than 0"))))
                        .addResponses("NotFound", error("The requested product or order does not exist", 404,
                                "Order with id 999 was not found", List.of()))
                        .addResponses("Conflict", error("Business rule, inventory, idempotency, or lock conflict. "
                                        + "For keyed order creation retries, reuse the same key and payload. "
                                        + "Use the same Idempotency-Key and payload for inventory retries; unkeyed calls can repeat changes.", 409,
                                "Resource is busy; retry the request", List.of()))
                        .addResponses("InternalError", error("Unexpected failure; internal details are not returned", 500,
                                "An unexpected error occurred", List.of())));
        ModelConverters.getInstance().readAll(ApiError.class).forEach(api.getComponents()::addSchemas);
        return api;
    }

    private ApiResponse error(String description, int status, String message, List<Map<String, String>> fields) {
        return new ApiResponse().description(description).content(new Content().addMediaType("application/json",
                new MediaType().schema(new Schema<>().$ref("#/components/schemas/ApiError"))
                        .addExamples("error", new Example().value(Map.of(
                                "timestamp", "2026-11-17T10:00:00Z", "status", status,
                                "error", switch (status) {
                                    case 400 -> "Bad Request";
                                    case 401 -> "Unauthorized";
                                    case 403 -> "Forbidden";
                                    case 404 -> "Not Found";
                                    case 409 -> "Conflict";
                                    default -> "Internal Server Error";
                                }, "message", message, "path", status == 404 ? "/api/orders/999" : "/api/orders",
                                "fieldErrors", fields)))));
    }
}
