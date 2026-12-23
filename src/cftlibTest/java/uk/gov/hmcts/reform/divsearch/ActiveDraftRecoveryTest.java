package uk.gov.hmcts.reform.divsearch;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.hmcts.reform.divsearch.citizen.event.ConfirmCaseMatch.CONFIRM_CASE_MATCH;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RecordCaseSearch.RECORD_CASE_SEARCH;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RequestPayment.REQUEST_PAYMENT;

class ActiveDraftRecoveryTest extends DivSearchCftlibTest {
    @Test
    void discoversOnlyTheRequestersActiveCasesAndRestoresCurrentProgress() throws Exception {
        String email = "divsearch-recovery-owner@example.com";
        var owner = createCitizen(email);
        assertNoActiveDraft(owner.token());
        String reference = createDraft(owner.token());
        String searchId = UUID.randomUUID().toString();
        submitEvent("/cases/" + reference, RECORD_CASE_SEARCH, owner.token(), Map.of("caseSearchRequest",
            Map.of("searchId", searchId, "reference", MATCHED_SOURCE.get("reference"))), 201);

        String freshSession = signIn(email, "citizen");
        JsonNode draft = awaitActiveDraft(freshSession, "/latestSearch/searchId", searchId);
        assertThat(draft.path("caseReference").asText()).isEqualTo(reference);
        assertThat(draft.path("state").asText()).isEqualTo("Draft");
        assertThat(draft.path("latestSearch").path("searchId").asText()).isEqualTo(searchId);
        assertThat(draft.path("latestSearch").path("sourceCase")).isEqualTo(json.valueToTree(MATCHED_SOURCE));
        assertThat(draft.path("canCancel").asBoolean()).isTrue();
        assertThat(draft.path("canStartPayment").asBoolean()).isFalse();
        var other = createCitizen("divsearch-recovery-other@example.com");
        assertNoActiveDraft(other.token());

        String otherReference = createDraft(other.token());
        awaitActiveDraft(other.token(), "/caseReference", otherReference);
        submitEvent("/cases/" + reference, CONFIRM_CASE_MATCH, freshSession, Map.of("confirmedSearchId", searchId),
            201);
        JsonNode ready = awaitActiveDraft(freshSession, "/state", "AwaitingPayment");
        assertThat(ready.path("caseReference").asText()).isEqualTo(reference);
        assertThat(ready.path("state").asText()).isEqualTo("AwaitingPayment");
        assertThat(ready.path("sourceCase")).isEqualTo(json.valueToTree(MATCHED_SOURCE));
        assertThat(ready.path("canCancel").asBoolean()).isTrue();
        assertThat(ready.path("canStartPayment").asBoolean()).isTrue();

        submitEvent("/cases/" + reference, REQUEST_PAYMENT, freshSession, Map.of(), 201);
        JsonNode locked = awaitActiveDraft(freshSession, "/canStartPayment", "false");
        assertThat(locked.path("caseReference").asText()).isEqualTo(reference);
        assertThat(locked.path("canCancel").asBoolean()).isFalse();
        assertThat(locked.path("canStartPayment").asBoolean()).isFalse();
        assertThat(locked.has("paymentAttempts")).isFalse();
        assertThat(locked.has("copyDocument")).isFalse();
    }

    @Test
    void recoversTheMostRecentlyModifiedActiveDraftAndExcludesCancelledRequests() throws Exception {
        var citizen = createCitizen("divsearch-recovery-latest@example.com");
        String first = createDraft(citizen.token());
        awaitActiveDraft(citizen.token(), "/caseReference", first);
        String second = createDraft(citizen.token());
        awaitActiveDraft(citizen.token(), "/caseReference", second);

        String searchId = UUID.randomUUID().toString();
        submitEvent("/cases/" + first, RECORD_CASE_SEARCH, citizen.token(), Map.of("caseSearchRequest",
            Map.of("searchId", searchId, "reference", MATCHED_SOURCE.get("reference"))), 201);
        var updatedFirst = awaitActiveDraft(citizen.token(), "/latestSearch/searchId", searchId);
        assertThat(updatedFirst.path("caseReference").asText()).isEqualTo(first);

        cancelDraft(first, citizen.token());
        var stillActive = send(draftApiRequest("/active?excludeCancelledReference=" + first, citizen.token())
            .GET().build(), 200);
        assertThat(stillActive.path("caseReference").asText()).isEqualTo(second);
        // Wait until the first cancellation is indexed so the restart needs to exclude only the second draft.
        awaitActiveDraft(citizen.token(), "/caseReference", second);
        cancelDraft(second, citizen.token());
        send(draftApiRequest("/active?excludeCancelledReference=" + second, citizen.token()).GET().build(), 204);
        awaitNoActiveDraft(citizen.token());
        assertThat(send(draftApiRequest("/" + first, citizen.token()).GET().build(), 200).path("state").asText())
            .isEqualTo("Cancelled");
    }

    @Test
    void recoversOnlyTheAssignedDraftEvenWhenTheRequesterHasBroaderCcdReadAccess() throws Exception {
        String ownerToken = createRequester("divsearch-recovery-caseworker@example.com", "caseworker",
            DivSearchDefinition.SUPERUSER_ACCESS_PROFILE).token();
        String otherToken = createRequester("divsearch-recovery-other-caseworker@example.com", "caseworker",
            DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE).token();

        String reference = createDraft(ownerToken);
        awaitActiveDraft(ownerToken, "/caseReference", reference);
        assertThat(readCase("/cases/" + reference, otherToken).path("id").asText()).isEqualTo(reference);
        assertNoActiveDraft(otherToken);

        String otherReference = createDraft(otherToken);
        awaitActiveDraft(otherToken, "/caseReference", otherReference);
        assertThat(readCase("/cases/" + otherReference, ownerToken).path("id").asText()).isEqualTo(otherReference);
        awaitActiveDraft(ownerToken, "/caseReference", reference);
    }

    private String createDraft(String token) throws Exception {
        return send(draftApiRequest("", token).POST(HttpRequest.BodyPublishers.noBody()).build(), 201)
            .path("caseReference").asText();
    }

    private void cancelDraft(String reference, String token) throws Exception {
        assertThat(send(draftApiRequest("/" + reference + "/cancel", token)
            .POST(HttpRequest.BodyPublishers.noBody()).build(), 200).path("state").asText()).isEqualTo("Cancelled");
    }

    private void assertNoActiveDraft(String token) throws Exception {
        var response = client.send(draftApiRequest("/active", token).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
    }
}
