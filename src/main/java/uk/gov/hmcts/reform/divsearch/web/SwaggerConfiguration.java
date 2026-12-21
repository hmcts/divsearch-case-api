package uk.gov.hmcts.reform.divsearch.web;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;

import static uk.gov.hmcts.reform.authorisation.filters.ServiceAuthFilter.AUTHORISATION;

@Configuration(proxyBeanMethods = false)
class SwaggerConfiguration {
    private static final String IDAM_BEARER = "idamBearer";
    private static final String S2S = "serviceAuthorization";

    @Bean
    OpenAPI divSearchOpenApi() {
        return new OpenAPI()
            .info(new Info()
                .title("DA Search Case API")
                .description("Creates DA Search drafts and handles callbacks from centralised CCD.")
                .version("0.1.0"))
            .addServersItem(new Server().url("/"))
            .schemaRequirement(IDAM_BEARER, new SecurityScheme()
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .description(
                    "IDAM bearer token sent in the Authorization header. Use the requester's token for POST /drafts."))
            .schemaRequirement(S2S, new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .in(SecurityScheme.In.HEADER)
                .name(AUTHORISATION)
                .description("HMCTS S2S token for an approved calling service. CCD callbacks require ccd_data."))
            .addSecurityItem(new SecurityRequirement().addList(IDAM_BEARER).addList(S2S));
    }

    @Bean
    OperationCustomizer describeAuthorizationWithTheSecurityScheme() {
        return (operation, handlerMethod) -> {
            // The SDK's about-to-start method also declares Authorization as an optional argument.
            if (operation.getParameters() != null) {
                operation.getParameters().removeIf(parameter -> "header".equals(parameter.getIn())
                    && HttpHeaders.AUTHORIZATION.equalsIgnoreCase(parameter.getName()));
            }
            return operation;
        };
    }
}
