package uk.gov.hmcts.reform.divsearch.smoke;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HealthSmokeTest {
    @Test
    void healthIsUp() throws IOException, InterruptedException {
        String testUrl = System.getenv("TEST_URL");
        assertThat(testUrl).as("TEST_URL must identify the running DA Search API").isNotBlank();
        var request = HttpRequest.newBuilder(URI.create(testUrl.replaceFirst("/+$", "") + "/health"))
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as("%s %s", request.method(), request.uri()).isEqualTo(200);
            assertThat(new ObjectMapper().readTree(response.body()).path("status").asText()).isEqualTo("UP");
        }
    }
}
