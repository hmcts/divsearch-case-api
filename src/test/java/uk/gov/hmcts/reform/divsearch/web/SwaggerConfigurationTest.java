package uk.gov.hmcts.reform.divsearch.web;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SwaggerConfigurationTest {
    private final SwaggerConfiguration configuration = new SwaggerConfiguration();

    @Test
    void buildsTheApiMetadataAndDeclaresBothAuthenticationSchemesTogether() {
        var spec = configuration.divSearchOpenApi();

        assertThat(spec.getInfo().getTitle()).isEqualTo("DA Search Case API");
        assertThat(spec.getSecurity()).singleElement()
            .satisfies(requirement -> assertThat(requirement).containsOnlyKeys("idamBearer", "serviceAuthorization"));
        var schemes = spec.getComponents().getSecuritySchemes();
        assertThat(schemes.get("idamBearer").getScheme()).isEqualTo("bearer");
        assertThat(schemes.get("serviceAuthorization").getIn()).isEqualTo(SecurityScheme.In.HEADER);
        assertThat(schemes.get("serviceAuthorization").getName()).isEqualTo("ServiceAuthorization");
    }

    @Test
    void removesOnlyTheRedundantAuthorizationHeaderParameter() {
        var operation = new Operation()
            .addParametersItem(new Parameter().name("authorization").in("header"))
            .addParametersItem(new Parameter().name("Authorization").in("query"))
            .addParametersItem(new Parameter().name("Client-Context").in("header"));

        assertThat(configuration.describeAuthorizationWithTheSecurityScheme().customize(operation, null))
            .isSameAs(operation);
        assertThat(operation.getParameters()).extracting(Parameter::getName).containsExactly(
            "Authorization", "Client-Context");
    }

    @Test
    void retainsAnOperationWithoutParameters() {
        var operation = new Operation();

        assertThat(configuration.describeAuthorizationWithTheSecurityScheme().customize(operation, null))
            .isSameAs(operation);
        assertThat(operation.getParameters()).isNull();
    }
}
