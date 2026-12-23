package uk.gov.hmcts.reform.divsearch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.context.SpringBootTest;
import uk.gov.hmcts.rse.ccd.lib.test.CftlibTest;
import uk.gov.hmcts.rse.ccd.lib.api.IdamUser;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.hmcts.reform.divsearch.citizen.event.ConfirmCaseMatch.CONFIRM_CASE_MATCH;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration.JURISDICTION;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.CreateDraft.CREATE_DRAFT;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RecordCaseSearch.RECORD_CASE_SEARCH;

@SpringBootTest(classes = DivSearchApplication.class, webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class DivSearchCftlibTest extends CftlibTest {
    private static final String DATA_STORE = System.getenv().getOrDefault(
        "DIVSEARCH_CFTLIB_DATA_STORE_URL", "http://localhost:4452/data"
    );
    private static final String CCD_MEDIA_TYPE = "application/vnd.uk.gov.hmcts.ccd-data-store-api.";
    static final Map<String, String> MATCHED_SOURCE = Map.of("reference", "12345678901234", "source",
        "FAMILYMAN");

    final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    final ObjectMapper json = new ObjectMapper();

    void assertCopyLinkEmailUnset(JsonNode saved) {
        JsonNode sendRecord = saved.path("data").path("copyLinkEmail");
        assertThat(sendRecord.hasNonNull("sentTo")).isFalse();
        assertThat(sendRecord.hasNonNull("sentAt")).isFalse();
    }

    void assertWrongState(HttpRequest request) throws Exception {
        assertThat(send(request, 422).toString()).contains("The case status did not qualify for the event");
    }

    String createAssignedDraft(String systemUpdateToken, String caseType, Identity requester) throws Exception {
        String casePath = createDraft(systemUpdateToken, caseType, requester.id());
        assignCreator(casePath, caseType, requester);
        return casePath;
    }

    void recordAndConfirmMatch(String casePath, String citizenToken) throws Exception {
        String searchId = UUID.randomUUID().toString();
        submitEvent(casePath, RECORD_CASE_SEARCH, citizenToken,
            Map.of("caseSearchRequest", Map.of("searchId", searchId, "reference", MATCHED_SOURCE.get("reference"))),
            201);
        submitEvent(casePath, CONFIRM_CASE_MATCH, citizenToken, Map.of("confirmedSearchId", searchId), 201);
    }

    String createDraft(String accessToken, String caseType, String requesterId) throws Exception {
        String caseTypePath = "/case-types/" + caseType;
        JsonNode event = send(startDraft(caseType, accessToken), 200);
        var submission = submission(event, CREATE_DRAFT, Map.of());
        submission.put("on_behalf_of_id", requesterId);
        JsonNode created = send(ccdRequest(caseTypePath + "/cases?ignore-warning=false", "create-case", accessToken)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(submission)))
            .build(), 201);
        String caseReference = created.path("id").asText();
        assertThat(caseReference).matches("[0-9]{16}");
        return "/cases/" + caseReference;
    }

    HttpRequest startDraft(String caseType, String token) {
        return ccdRequest("/internal/case-types/" + caseType + "/event-triggers/" + CREATE_DRAFT
            + "?ignore-warning=false", "ui-start-case-trigger", token).GET().build();
    }

    void assignCreator(String casePath, String caseType, Identity requester) throws Exception {
        cftlib().configureRoleAssignments(json.writeValueAsString(List.of(Map.of(
            "id", requester.id(), "roleAssignments", List.of(Map.of(
                "roleType", "CASE",
                "roleName", DivSearchDefinition.CREATOR_ACCESS_PROFILE,
                "grantType", "SPECIFIC",
                "roleCategory", "CITIZEN",
                "classification", "PUBLIC",
                "readOnly", false,
                "attributes", Map.of("caseId", casePath.substring("/cases/".length()),
                    "caseType", caseType, "jurisdiction", JURISDICTION),
                "authorisations", List.of()
            ))
        ))));
    }

    private Map<String, Object> submission(JsonNode event, String eventId, Map<String, ?> data) {
        String eventToken = event.path("event_token").asText();
        assertThat(eventToken).isNotBlank();
        return new HashMap<>(Map.of(
            "data", data,
            "event", Map.of("id", eventId, "summary", "", "description", ""),
            "event_token", eventToken,
            "ignore_warning", false
        ));
    }

    JsonNode submitEvent(
        String casePath, String eventId, String accessToken, Map<String, ?> data, int expectedStatus
    ) throws Exception {
        JsonNode event = send(startEvent(casePath, eventId, accessToken), 200);
        return send(submitEventRequest(casePath, eventId, accessToken, event, data), expectedStatus);
    }

    HttpRequest submitEventRequest(
        String casePath, String eventId, String accessToken, JsonNode event, Map<String, ?> data
    ) throws Exception {
        return ccdRequest(casePath + "/events", "create-event", accessToken)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(submission(event, eventId, data))))
            .build();
    }

    HttpRequest startEvent(String casePath, String eventId, String accessToken) {
        return ccdRequest("/internal" + casePath + "/event-triggers/" + eventId + "?ignore-warning=false",
            "ui-start-event-trigger", accessToken).GET().build();
    }

    JsonNode readCase(String casePath, String accessToken) throws Exception {
        return send(ccdRequest(casePath, "case", accessToken).GET().build(), 200);
    }

    JsonNode readCaseView(String casePath, String token) throws Exception {
        return send(ccdRequest("/internal" + casePath, "ui-case-view", token).GET().build(), 200);
    }

    String signIn(String email, String roleName) throws Exception {
        return signInIdentity(email, roleName).token();
    }

    Identity createCitizen(String email) throws Exception {
        return createRequester(email, "citizen");
    }

    Identity createRequester(String email, String... roles) throws Exception {
        cftlib().createIdamUser(IdamUser.quickLogin("DA Search", "Search", "Requester", email, roles));
        return signInIdentity(email, roles);
    }

    HttpRequest.Builder draftApiRequest(String path, String token) {
        return HttpRequest.newBuilder(URI.create("http://localhost:4013/drafts" + path))
            .timeout(Duration.ofSeconds(10))
            .header("Authorization", "Bearer " + token)
            .header("ServiceAuthorization", generateDummyS2SToken("divsearch_frontend"));
    }

    JsonNode awaitActiveDraft(String token, String pointer, String expectedValue) throws Exception {
        return awaitDraftDiscovery(token, 200, body -> expectedValue.equals(body.at(pointer).asText()),
            pointer + " = " + expectedValue);
    }

    void awaitNoActiveDraft(String token) throws Exception {
        awaitDraftDiscovery(token, 204, body -> true, "no active draft");
    }

    private JsonNode awaitDraftDiscovery(String token, int expectedStatus, Predicate<JsonNode> expectedBody,
        String expectation) throws Exception {
        var request = draftApiRequest("/active", token).GET().build();
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        while (true) {
            if (response.statusCode() == expectedStatus) {
                var body = json.readTree(response.body());
                if (expectedBody.test(body)) {
                    return body;
                }
            }
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("Expected " + expectation + " after indexing, last HTTP status "
                    + response.statusCode());
            }
            Thread.sleep(250);
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    Identity signInIdentity(String email, String... expectedRoles) throws Exception {
        String form = "grant_type=password&client_id=cftlib&client_secret=cftlib&scope=openid+profile+roles"
            + "&username=" + URLEncoder.encode(email, StandardCharsets.UTF_8) + "&password=password";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:5062/o/token"))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build();
        String token = send(request, 200).path("access_token").asText();
        assertThat(token).isNotBlank();

        HttpRequest userInfo = HttpRequest.newBuilder(URI.create("http://localhost:5062/o/userinfo"))
            .timeout(Duration.ofSeconds(30))
            .header("Authorization", "Bearer " + token)
            .GET().build();
        JsonNode user = send(userInfo, 200);
        var roles = assertThat(user.path("roles")).extracting(JsonNode::asText);
        roles.contains(expectedRoles);
        if (!List.of(expectedRoles).contains("citizen")) {
            roles.doesNotContain("citizen");
        } else if (expectedRoles.length == 1) {
            roles.containsExactly("citizen");
        }
        String id = user.path("uid").asText();
        assertThat(id).isNotBlank();
        return new Identity(token, id);
    }

    void assertDenied(HttpRequest request) throws Exception {
        var response = client.send(request, HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode())
            .as("%s %s", request.method(), request.uri())
            .isIn(403, 404);
    }

    HttpRequest.Builder ccdRequest(String path, String mediaType, String accessToken) {
        return HttpRequest.newBuilder(URI.create(DATA_STORE + path))
            .timeout(Duration.ofSeconds(45))
            .header("experimental", "true")
            .header("Accept", CCD_MEDIA_TYPE + mediaType + ".v2+json;charset=UTF-8")
            .header("Authorization", "Bearer " + accessToken)
            .header("ServiceAuthorization", generateDummyS2SToken("ccd_gw"));
    }

    JsonNode send(HttpRequest request, int expectedStatus) throws Exception {
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode())
            .as("%s %s returned %s", request.method(), request.uri(), response.statusCode())
            .isEqualTo(expectedStatus);
        return json.readTree(response.body());
    }

    record Identity(String token, String id) {
    }
}
