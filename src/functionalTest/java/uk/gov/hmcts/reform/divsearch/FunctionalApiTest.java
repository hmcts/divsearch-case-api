package uk.gov.hmcts.reform.divsearch;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;

import static org.assertj.core.api.Assertions.assertThat;

class FunctionalApiTest {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Test
    void sdkCallbackRejectsUnauthenticatedRequests() throws IOException, InterruptedException {
        String payload = """
            {
              "event_id": "create-draft",
              "case_details": {
                "jurisdiction": "DIVORCE",
                "case_type_id": "%s",
                "state": "Draft",
                "case_data": {}
              }
            }
            """.formatted(DivSearchDefinition.caseTypeId(System.getenv("DIVSEARCH_CASE_TYPE_SUFFIX")));
        var request = request("/callbacks/about-to-submit?eventId=create-draft")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload))
            .build();
        var response = client.send(request, HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    void nonCallbackEndpointRequiresAnIdamToken() throws IOException, InterruptedException {
        var response = client.send(request("/info").GET().build(), HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isEqualTo(401);
    }

    private HttpRequest.Builder request(String path) {
        String testUrl = System.getenv("TEST_URL");
        assertThat(testUrl).as("TEST_URL must identify the running DA Search API").isNotBlank();
        return HttpRequest.newBuilder(URI.create(testUrl.replaceFirst("/+$", "") + path))
            .timeout(Duration.ofSeconds(30));
    }
}
