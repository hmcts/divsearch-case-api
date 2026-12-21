package uk.gov.hmcts.reform.divsearch;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

class SwaggerPublisherTest extends DivSearchHttpTest {
    @Test
    void exportsTheDraftAndCallbackContractWithBothAuthenticationRequirements() throws Exception {
        var response = send(request("/v3/api-docs").GET());

        assertThat(response.statusCode()).isEqualTo(200);
        var specification = json.readTree(response.body());
        assertThat(specification.at("/info/title").asText()).isEqualTo("DA Search Case API");
        var draft = specification.at("/paths/~1drafts/post");
        var callback = specification.at("/paths/~1callbacks~1about-to-submit/post");
        assertThat(draft.isObject()).isTrue();
        assertThat(specification.at("/paths/~1drafts~1active/get").isObject()).isTrue();
        assertThat(callback.isObject()).isTrue();
        assertThat(draft.has("security")).isFalse();
        assertThat(callback.has("security")).isFalse();
        assertThat(specification.at("/paths/~1callbacks~1about-to-start/post/parameters"))
            .extracting(parameter -> parameter.path("name").asText())
            .containsExactly("Client-Context");
        assertThat(specification.at("/components/securitySchemes/idamBearer/type").asText()).isEqualTo("http");
        assertThat(specification.at("/components/securitySchemes/idamBearer/scheme").asText()).isEqualTo("bearer");
        assertThat(specification.at("/components/securitySchemes/serviceAuthorization/type").asText())
            .isEqualTo("apiKey");
        assertThat(specification.at("/components/securitySchemes/serviceAuthorization/in").asText())
            .isEqualTo("header");
        assertThat(specification.at("/components/securitySchemes/serviceAuthorization/name").asText())
            .isEqualTo("ServiceAuthorization");
        var security = specification.path("security");
        assertThat(security).hasSize(1);
        assertThat(security.get(0).properties()).extracting(entry -> entry.getKey())
            .containsExactlyInAnyOrder("idamBearer", "serviceAuthorization");
        verifyNoInteractions(idamApi, serviceAuth);

        var output = Path.of(System.getProperty("divsearch.openapi.output", "build/openapi/divsearch-case-api.json"));
        Files.createDirectories(output.getParent());
        Files.writeString(output, response.body());
    }

    @Test
    void servesSwaggerUiAndItsConfigurationWithoutAuthentication() throws Exception {
        var redirect = send(request("/swagger-ui.html").GET());

        assertThat(redirect.statusCode()).isEqualTo(302);
        assertThat(redirect.headers().firstValue("Location")).hasValue("/swagger-ui/index.html");
        var index = send(request("/swagger-ui/index.html").GET());
        assertThat(index.statusCode()).isEqualTo(200);
        assertThat(index.body()).contains("Swagger UI", "swagger-ui-bundle.js");
        assertThat(send(request("/swagger-ui/swagger-ui-bundle.js").GET()).statusCode()).isEqualTo(200);
        var config = send(request("/v3/api-docs/swagger-config").GET());
        assertThat(config.statusCode()).isEqualTo(200);
        assertThat(json.readTree(config.body()).path("url").asText()).isEqualTo("/v3/api-docs");
        verifyNoInteractions(idamApi, serviceAuth);
    }

    @Test
    void doesNotExemptOtherVersionedPaths() throws Exception {
        assertThat(send(request("/v3/other").GET()).statusCode()).isEqualTo(401);
        verifyNoInteractions(idamApi, serviceAuth);
    }
}
