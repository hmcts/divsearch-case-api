package uk.gov.hmcts.reform.divsearch.draft;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.rse.ccd.lib.ControlPlane;

import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static uk.gov.hmcts.reform.authorisation.filters.ServiceAuthFilter.AUTHORISATION;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration.JURISDICTION;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_UPDATE_UNCONFIRMED;

@Component
class LocalCopyStore {
    private final HttpClient client;
    private final Supplier<String> uploadToken;
    private final URI documentsUrl;
    private final ObjectMapper mapper;

    @Autowired
    LocalCopyStore(
        @Value("${divsearch.cftlib.cdam-url:http://localhost:4455}") String baseUrl,
        ObjectMapper mapper
    ) {
        this(URI.create(baseUrl).resolve("/cases/documents"), mapper,
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
            // Local CDAM permits this fixture identity to upload DIVORCE documents.
            () -> ControlPlane.getApi().generateDummyS2SToken("xui_webapp"));
    }

    LocalCopyStore(URI documentsUrl, ObjectMapper mapper, HttpClient client, Supplier<String> uploadToken) {
        this.documentsUrl = documentsUrl;
        this.mapper = mapper;
        this.client = client;
        this.uploadToken = uploadToken;
    }

    Map<String, String> store(String systemUpdateToken, String caseType) {
        String boundary = UUID.randomUUID().toString();
        var body = new StringBuilder();
        Map.of("classification", "PUBLIC", "caseTypeId", caseType, "jurisdictionId", JURISDICTION)
            .forEach((name, value) -> body.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"").append(name).append("\"\r\n\r\n")
                .append(value).append("\r\n"));
        body.append("--").append(boundary).append("\r\n")
            .append("Content-Disposition: form-data; name=\"files\"; filename=\"copy.txt\"\r\n")
            .append("Content-Type: text/plain\r\n\r\nSynthetic DA Search copy\r\n--").append(boundary).append("--\r\n");
        var request = HttpRequest.newBuilder(documentsUrl)
            .timeout(Duration.ofSeconds(10)).header(AUTHORIZATION, systemUpdateToken)
            .header(AUTHORISATION, uploadToken.get())
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new DraftException(REQUEST_UPDATE_UNCONFIRMED);
            }
            var document = mapper.readTree(response.body()).path("documents").path(0);
            var links = document.path("_links");
            var copy = new HashMap<>(Map.of(
                "document_url", links.path("self").path("href").asText(),
                "document_binary_url", links.path("binary").path("href").asText(),
                "document_filename", document.path("originalDocumentName").asText()
            ));
            if (copy.values().stream().anyMatch(value -> !StringUtils.hasText(value))) {
                throw new DraftException(REQUEST_UPDATE_UNCONFIRMED);
            }
            if (document.hasNonNull("hashToken")) {
                copy.put("document_hash", document.path("hashToken").asText());
            }
            return copy;
        } catch (IOException failure) {
            throw new DraftException(REQUEST_UPDATE_UNCONFIRMED, failure);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new DraftException(REQUEST_UPDATE_UNCONFIRMED, failure);
        }
    }
}
