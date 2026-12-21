package uk.gov.hmcts.reform.divsearch;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.SUPERUSER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.CITIZEN_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.OTHER_REQUESTER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.SYSTEM_UPDATE_EMAIL;
import static uk.gov.hmcts.reform.divsearch.citizen.event.CancelRequest.CANCEL_REQUEST;
import static uk.gov.hmcts.reform.divsearch.citizen.event.ConfirmCaseMatch.CONFIRM_CASE_MATCH;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RecordCaseSearch.RECORD_CASE_SEARCH;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentAttempt.RECORD_PAYMENT_ATTEMPT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentServiceRequest.RECORD_PAYMENT_SERVICE_REQUEST;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RequestPayment.REQUEST_PAYMENT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentFailure.RECORD_PAYMENT_FAILURE;

class DraftJourneyTest extends DivSearchCftlibTest {
    private static final String FAMILYMAN_SAMPLE = "12345678901234";
    private static final String NFD_SAMPLE = "1738-6691-1718-6360";
    private static final String LOOKUP_MISS = "11111111111111";
    private static final String LOOKUP_ERROR = "99999999999999";

    @Test
    void recordsTheOwnersSearchesAndConfirmsOnlyTheLatestMatchBeforeCancellation() throws Exception {
        final var citizen = signInIdentity(CITIZEN_EMAIL, "citizen");
        String owner = citizen.token();
        String reference = createFor(owner);
        String draftPath = "/drafts/" + reference;

        var draft = get(draftPath, owner, 200);
        assertStatus(draft, "Draft", true, false);
        assertThat(draft.path("sourceCase").isNull()).isTrue();
        assertThat(draft.path("latestSearch").isNull()).isTrue();
        String other = signIn(OTHER_REQUESTER_EMAIL, "caseworker");
        assertThat(get(draftPath, other, 404).path("code").asText()).isEqualTo("REQUEST_NOT_FOUND");
        final String superuserToken = signIn(SUPERUSER_EMAIL, DivSearchDefinition.SUPERUSER_ACCESS_PROFILE);
        assertThat(get(draftPath, superuserToken, 200).path("state").asText()).isEqualTo("Draft");
        cancel(draftPath, superuserToken, 404);
        final String first = UUID.randomUUID().toString();
        record(draftPath, other, first, FAMILYMAN_SAMPLE, 404);
        confirm(draftPath, other, first, 404);
        cancel(draftPath, other, 404);
        final String casePath = "/cases/" + reference;
        final String systemUpdateToken = signIn(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        assertDenied(startEvent(casePath, CANCEL_REQUEST, systemUpdateToken));
        assertDenied(startEvent(casePath, RECORD_CASE_SEARCH, systemUpdateToken));
        assertDenied(startEvent(casePath, CONFIRM_CASE_MATCH, systemUpdateToken));
        assertDenied(startEvent(casePath, RECORD_CASE_SEARCH, other));

        var hit = record(draftPath, owner, first, FAMILYMAN_SAMPLE, 200);
        assertStatus(hit, "Draft", true, false);
        assertThat(hit.path("sourceCase").isNull()).isTrue();
        assertThat(hit.path("latestSearch").path("sourceCase")).isEqualTo(json.valueToTree(MATCHED_SOURCE));
        var miss = record(draftPath, owner, UUID.randomUUID().toString(), LOOKUP_MISS, 200);
        assertThat(miss.path("latestSearch").path("sourceCase").isNull()).isTrue();
        confirm(draftPath, owner, first, 409);
        final String failedId = UUID.randomUUID().toString();
        var error = record(draftPath, owner, failedId, LOOKUP_ERROR, 200);
        assertThat(error.path("latestSearch").path("outcome").asText()).isEqualTo("ERROR");
        assertThat(record(draftPath, owner, failedId, LOOKUP_ERROR, 200)).isEqualTo(error);
        assertThat(record(draftPath, owner, first, FAMILYMAN_SAMPLE, 200)).isEqualTo(error);
        record(draftPath, owner, first, LOOKUP_MISS, 409);

        final String latest = UUID.randomUUID().toString();
        final var replacement = Map.of("reference", "1738669117186360", "source", "CCD_NFD");
        record(draftPath, owner, latest, NFD_SAMPLE, 200);
        var prepared = confirm(draftPath, owner, latest, 200);
        assertStatus(prepared, "AwaitingPayment", true, true);
        assertThat(prepared.path("sourceCase")).isEqualTo(json.valueToTree(replacement));
        assertThat(confirm(draftPath, owner, latest, 200)).isEqualTo(prepared);
        assertThat(confirm(draftPath, owner, first, 409)
            .path("code").asText()).isEqualTo("REQUEST_CONFLICT");
        record(draftPath, owner, UUID.randomUUID().toString(), LOOKUP_MISS, 409);
        assertThat(get(draftPath, owner, 200)).isEqualTo(prepared);

        var cancelled = cancel(draftPath, owner, 200);
        assertStatus(cancelled, "Cancelled", false, false);
        assertThat(cancel(draftPath, owner, 200)).isEqualTo(cancelled);
        assertThat(get(draftPath, owner, 200)).isEqualTo(cancelled);
        assertThat(cancelled.path("sourceCase")).isEqualTo(prepared.path("sourceCase"));
        confirm(draftPath, owner, latest, 409);
        get(draftPath, other, 404);
        var citizenData = readCase(casePath, owner).path("data");
        assertThat(citizenData.hasNonNull("caseSearches")).isFalse();
        assertThat(citizenData.hasNonNull("paymentAttempts")).isFalse();
        assertThat(citizenData.hasNonNull("copyDocument")).isFalse();
        assertThat(citizenData.path("latestCaseSearch").hasNonNull("referenceDigest")).isFalse();
        var superuserView = readCaseView(casePath, superuserToken);
        assertThat(superuserView.path("events"))
            .filteredOn(event -> CANCEL_REQUEST.equals(event.path("event_id").asText()))
            .hasSize(1);
        assertThat(superuserView.path("events"))
            .filteredOn(event -> RECORD_CASE_SEARCH.equals(event.path("event_id").asText())).hasSize(4);
        assertThat(readCase(casePath, superuserToken).path("state").asText()).isEqualTo("Cancelled");
        assertThat(superuserView.path("events"))
            .filteredOn(event -> RECORD_CASE_SEARCH.equals(event.path("event_id").asText())
                || CONFIRM_CASE_MATCH.equals(event.path("event_id").asText())
                || CANCEL_REQUEST.equals(event.path("event_id").asText()))
            .hasSize(6).allSatisfy(event -> {
                assertThat(event.path("user_id").asText()).isEqualTo(citizen.id());
                assertThat(event.hasNonNull("proxied_by")).isFalse();
            });
        var saved = readCase(casePath, systemUpdateToken).path("data");
        assertThat(saved.path("caseSearchRequest").hasNonNull("reference")).isFalse();
        var searches = saved.path("caseSearches");
        assertThat(searches).extracting(row -> row.path("value").path("outcome").asText())
            .containsExactly("MATCHED", "NO_MATCH", "ERROR", "MATCHED");

        var nextDraft = "/drafts/" + createFor(owner);
        assertThat(nextDraft).isNotEqualTo(draftPath);
        var firstMiss = record(nextDraft, owner, UUID.randomUUID().toString(), LOOKUP_MISS, 200);
        assertStatus(firstMiss, "Draft", true, false);
        assertThat(firstMiss.path("latestSearch").path("sourceCase").isNull()).isTrue();
    }

    @Test
    void allowsCancellingAnUnpreparedDraftAndBlocksAnUnresolvedPayment() throws Exception {
        String owner = signIn(CITIZEN_EMAIL, "citizen");
        String unprepared = "/drafts/" + createFor(owner);
        assertStatus(cancel(unprepared, owner, 200), "Cancelled", false, false);

        String reference = createFor(owner);
        String draftPath = "/drafts/" + reference;
        String casePath = "/cases/" + reference;
        String searchId = UUID.randomUUID().toString();
        record(draftPath, owner, searchId, FAMILYMAN_SAMPLE, 200);
        confirm(draftPath, owner, searchId, 200);
        submitEvent(casePath, REQUEST_PAYMENT, owner, Map.of(), 201);
        assertStatus(get(draftPath, owner, 200), "AwaitingPayment", false, false);
        cancel(draftPath, owner, 409);
        String systemUpdateToken = signIn(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        var blocked = submitEvent(casePath, CANCEL_REQUEST, owner, Map.of(), 422);
        assertThat(blocked.toString()).contains("unresolved or successful payment");

        submitEvent(casePath, RECORD_PAYMENT_SERVICE_REQUEST, systemUpdateToken,
            Map.of("paymentServiceRequestReference", "service-request-test"), 201);
        submitEvent(casePath, RECORD_PAYMENT_ATTEMPT, systemUpdateToken,
            Map.of("paymentReference", "payment-attempt-test"),
            201);
        var inProgress = get(draftPath, owner, 200);
        assertStatus(inProgress, "AwaitingPayment", false, false);
        assertThat(inProgress.path("paymentStatus").asText()).isEqualTo("inProgress");
        cancel(draftPath, owner, 409);

        submitEvent(casePath, RECORD_PAYMENT_FAILURE, systemUpdateToken,
            Map.of("paymentReference", "payment-attempt-test", "paymentStatus", "declined"), 201);
        var failed = get(draftPath, owner, 200);
        assertStatus(failed, "AwaitingPayment", true, true);
        assertThat(failed.path("paymentStatus").asText()).isEqualTo("declined");
        assertStatus(cancel(draftPath, owner, 200), "Cancelled", false, false);
        assertThat(readCase(casePath, systemUpdateToken).path("data").path("paymentAttempts")).hasSize(1);
    }

    private String createFor(String owner) throws Exception {
        return send(apiRequest("/drafts", owner).POST(HttpRequest.BodyPublishers.noBody()).build(), 201)
            .path("caseReference").asText();
    }

    private JsonNode get(String path, String token, int status) throws Exception {
        return send(apiRequest(path, token).GET().build(), status);
    }

    private JsonNode record(String path, String token, String searchId, String reference, int status) throws Exception {
        return post(path + "/case-searches", token, Map.of("searchId", searchId, "reference", reference), status);
    }

    private JsonNode confirm(String path, String token, String searchId, int status) throws Exception {
        return post(path + "/confirm-case-match", token, Map.of("searchId", searchId), status);
    }

    private JsonNode post(String path, String token, Map<String, Object> body, int status) throws Exception {
        return send(apiRequest(path, token).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
            .build(), status);
    }

    private JsonNode cancel(String path, String token, int status) throws Exception {
        return send(apiRequest(path + "/cancel", token).POST(HttpRequest.BodyPublishers.noBody()).build(), status);
    }

    private HttpRequest.Builder apiRequest(String path, String token) {
        return HttpRequest.newBuilder(URI.create("http://localhost:4013" + path))
            .header("Authorization", "Bearer " + token)
            .header("ServiceAuthorization", generateDummyS2SToken("divsearch_frontend"));
    }

    private void assertStatus(JsonNode status, String state, boolean canCancel, boolean canStartPayment) {
        assertThat(status.path("state").asText()).isEqualTo(state);
        assertThat(status.path("canCancel").booleanValue()).isEqualTo(canCancel);
        assertThat(status.path("canStartPayment").booleanValue()).isEqualTo(canStartPayment);
        assertThat(status.has("paymentAttempts")).isFalse();
        assertThat(status.has("copyDocument")).isFalse();
    }
}
