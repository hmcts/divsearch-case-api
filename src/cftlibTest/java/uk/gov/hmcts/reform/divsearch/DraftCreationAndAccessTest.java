package uk.gov.hmcts.reform.divsearch;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration.JURISDICTION;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.SUPERUSER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.CITIZEN_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.OTHER_REQUESTER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.REQUESTER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.SYSTEM_UPDATE_EMAIL;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.CreateDraft.CREATE_DRAFT;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RequestPayment.REQUEST_PAYMENT;
import static uk.gov.hmcts.reform.divsearch.citizen.event.ConfirmCaseMatch.CONFIRM_CASE_MATCH;

class DraftCreationAndAccessTest extends DivSearchCftlibTest {
    @Test
    void createsADraftAndGrantsCaseAccessForACitizenWithoutCaseworkerRoles() throws Exception {
        var citizen = signInIdentity(CITIZEN_EMAIL, "citizen");
        String caseType = DivSearchDefinition.caseTypeId(System.getenv("DIVSEARCH_CASE_TYPE_SUFFIX"));
        assertDenied(startDraft(caseType, citizen.token()));

        var request = HttpRequest.newBuilder(URI.create("http://localhost:4013/drafts"))
            .header("Authorization", "Bearer " + citizen.token())
            .header("ServiceAuthorization", generateDummyS2SToken("divsearch_frontend"))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
        String reference = send(request, 201).path("caseReference").asText();
        assertThat(reference).matches("[0-9]{16}");

        JsonNode draft = readCase("/cases/" + reference, citizen.token());
        assertThat(draft.path("case_type").asText()).isEqualTo(caseType);
        assertThat(draft.path("state").asText()).isEqualTo("Draft");
    }

    @Test
    void draftEndpointCreatesAndGrantsAccessForTheVerifiedRequester() throws Exception {
        var requester = signInIdentity(REQUESTER_EMAIL, "caseworker");
        var other = signInIdentity(OTHER_REQUESTER_EMAIL, "caseworker");
        var request = HttpRequest.newBuilder(URI.create("http://localhost:4013/drafts"))
            .header("Authorization", "Bearer " + requester.token())
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("requesterId", other.id()))));

        assertThat(client.send(request.copy().build(), HttpResponse.BodyHandlers.discarding()).statusCode())
            .isEqualTo(401);
        String reference = send(request.header("ServiceAuthorization", generateDummyS2SToken("divsearch_frontend"))
            .build(), 201).path("caseReference").asText();
        assertThat(reference).matches("[0-9]{16}");
        String casePath = "/cases/" + reference;
        JsonNode draft = readCase(casePath, requester.token());
        assertThat(draft.path("case_type").asText())
            .isEqualTo(DivSearchDefinition.caseTypeId(System.getenv("DIVSEARCH_CASE_TYPE_SUFFIX")));
        assertThat(draft.path("state").asText()).isEqualTo("Draft");
        assertDenied(ccdRequest(casePath, "case", other.token()).GET().build());
        var superuserToken = signIn(SUPERUSER_EMAIL, DivSearchDefinition.SUPERUSER_ACCESS_PROFILE);
        JsonNode audit = readCaseView(casePath, superuserToken).path("events").path(0);
        assertThat(audit.path("event_id").asText()).isEqualTo(CREATE_DRAFT);
        assertThat(audit.path("user_id").asText()).isEqualTo(requester.id());
        var systemUpdateUser = signInIdentity(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        assertThat(audit.path("proxied_by").asText()).isEqualTo(systemUpdateUser.id());

    }

    @Test
    void requiresAnExplicitCreatorGrantAfterCreatingOnBehalfOfTheRequester() throws Exception {
        String superuserToken = signIn(SUPERUSER_EMAIL, DivSearchDefinition.SUPERUSER_ACCESS_PROFILE);
        var systemUpdateUser = signInIdentity(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        var requester = signInIdentity(REQUESTER_EMAIL, "caseworker");
        String caseType = DivSearchDefinition.caseTypeId(System.getenv("DIVSEARCH_CASE_TYPE_SUFFIX"));
        assertDenied(startDraft(caseType, superuserToken));
        assertDenied(startDraft(caseType, requester.token()));
        String casePath = createDraft(systemUpdateUser.token(), caseType, requester.id());
        assertDenied(ccdRequest(casePath, "case", requester.token()).GET().build());
        assertDenied(startEvent(casePath, CONFIRM_CASE_MATCH, requester.token()));
        assignCreator(casePath, caseType, requester);
        JsonNode saved = readCase(casePath, superuserToken);
        assertThat(saved.path("jurisdiction").asText()).isEqualTo(JURISDICTION);
        assertThat(saved.path("case_type").asText()).isEqualTo(caseType);
        assertThat(saved.path("state").asText()).isEqualTo("Draft");
        assertThat(saved.path("data").hasNonNull("paymentStatus")).isFalse();
        assertThat(saved.path("data").path("sourceCase").hasNonNull("reference")).isFalse();
        assertThat(saved.path("data").path("sourceCase").hasNonNull("source")).isFalse();
        assertCopyLinkEmailUnset(saved);
        assertThat(saved.path("data").path("callbackMarker").asText()).isEqualTo("callback-executed");

        assertDenied(startEvent(casePath, CONFIRM_CASE_MATCH, superuserToken));
        assertDenied(startEvent(casePath, CONFIRM_CASE_MATCH, systemUpdateUser.token()));
        send(startEvent(casePath, CONFIRM_CASE_MATCH, requester.token()), 200);
        var other = signInIdentity(OTHER_REQUESTER_EMAIL, "caseworker");
        assertDenied(ccdRequest(casePath, "case", other.token()).GET().build());

        JsonNode superuserView = readCaseView(casePath, superuserToken);
        assertThat(superuserView.path("triggers")).isEmpty();
        assertThat(superuserView.path("events"))
            .anySatisfy(event -> {
                assertThat(event.path("event_id").asText()).isEqualTo(CREATE_DRAFT);
                assertThat(event.path("user_id").asText()).isEqualTo(requester.id());
                assertThat(event.path("proxied_by").asText()).isEqualTo(systemUpdateUser.id());
            });
    }

    @Test
    void restrictsPaymentIntentToTheAssignedRequesterAfterPreparation() throws Exception {
        String systemUpdateToken = signIn(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        var requester = signInIdentity(REQUESTER_EMAIL, "caseworker");
        var other = signInIdentity(OTHER_REQUESTER_EMAIL, "caseworker");
        String caseType = DivSearchDefinition.caseTypeId(System.getenv("DIVSEARCH_CASE_TYPE_SUFFIX"));
        String casePath = createAssignedDraft(systemUpdateToken, caseType, requester);
        assertWrongState(startEvent(casePath, REQUEST_PAYMENT, requester.token()));
        String otherCase = createAssignedDraft(systemUpdateToken, caseType, other);
        recordAndConfirmMatch(otherCase, other.token());
        send(startEvent(otherCase, REQUEST_PAYMENT, other.token()), 200);

        recordAndConfirmMatch(casePath, requester.token());
        String superuserToken = signIn(SUPERUSER_EMAIL, DivSearchDefinition.SUPERUSER_ACCESS_PROFILE);
        assertDenied(startEvent(casePath, REQUEST_PAYMENT, superuserToken));
        assertDenied(startEvent(casePath, REQUEST_PAYMENT, other.token()));

        JsonNode before = readCase(casePath, systemUpdateToken).path("data");
        assertThat(before.hasNonNull("paymentStatus")).isFalse();
        JsonNode started = send(startEvent(casePath, REQUEST_PAYMENT, requester.token()), 200);
        JsonNode denied = send(submitEventRequest(casePath, REQUEST_PAYMENT, other.token(), started, Map.of()),
            422);
        assertThat(denied.path("message").asText()).isEqualTo("Cannot find user roles for the user");
        JsonNode after = readCase(casePath, systemUpdateToken).path("data");
        assertThat(after).isEqualTo(before);

        send(submitEventRequest(casePath, REQUEST_PAYMENT, requester.token(), started, Map.of()), 201);
        assertThat(readCase(casePath, systemUpdateToken).path("data").path("paymentRequested").asText())
            .isEqualTo("Yes");
    }
}
