package uk.gov.hmcts.reform.divsearch;

import com.google.common.hash.Hashing;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.SUPERUSER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.SYSTEM_UPDATE_EMAIL;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RequestPayment.REQUEST_PAYMENT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentAttempt.RECORD_PAYMENT_ATTEMPT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentServiceRequest.RECORD_PAYMENT_SERVICE_REQUEST;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentSuccess.RECORD_PAYMENT_SUCCESS;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.SendNotification.SEND_NOTIFICATION;

class LocalPaymentSimulationTest extends DivSearchCftlibTest {
    private static final String CASE_TYPE = DivSearchDefinition.caseTypeId(System.getenv("DIVSEARCH_CASE_TYPE_SUFFIX"));
    private static final String FRONTEND = "divsearch_frontend";

    @Test
    void recordsPaymentAndNotificationAndOnlyAcknowledgesReplayForTheSameRequester() throws Exception {
        var requester = createRequester("divsearch-completion@example.com", "caseworker",
            DivSearchDefinition.SUPERUSER_ACCESS_PROFILE);
        var other = createRequester("divsearch-foreign-completion@example.com", "caseworker",
            DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        var systemUpdateUser = signInIdentity(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        var systemUpdateToken = systemUpdateUser.token();
        String casePath = createAssignedDraft(systemUpdateToken, CASE_TYPE, requester);
        assertThat(send(simulate(casePath, requester.token(), FRONTEND), 409).path("code").asText())
            .isEqualTo("REQUEST_CONFLICT");

        recordAndConfirmMatch(casePath, requester.token());
        assertThat(readCase(casePath, other.token()).path("state").asText()).isEqualTo("AwaitingPayment");
        assertThat(send(simulate(casePath, other.token(), FRONTEND), 404).path("code").asText())
            .isEqualTo("REQUEST_NOT_FOUND");
        assertThat(client.send(simulate(casePath, requester.token(), "ccd_data"),
            HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        assertThat(send(simulate(casePath, systemUpdateToken, FRONTEND), 404).path("code").asText())
            .isEqualTo("REQUEST_NOT_FOUND");

        var reply = send(simulate(casePath, requester.token(), FRONTEND), 200);
        assertThat(reply).isEqualTo(json.valueToTree(Map.of(
            "caseReference", reference(casePath), "state", "Completed")));
        var saved = readCase(casePath, systemUpdateToken);
        assertThat(saved.path("state").asText()).isEqualTo("Completed");
        var data = saved.path("data");
        assertThat(data.path("paymentStatus").asText()).isEqualTo("success");
        assertThat(data.path("paymentAttempts")).hasSize(1);
        assertThat(data.path("paymentAttempts").path(0).path("value").path("status").asText()).isEqualTo("success");
        assertThat(data.path("copyDocument").path("document_url").asText()).isNotBlank();
        assertThat(data.path("copyLinkEmail").path("sentTo").asText()).isEqualTo("divsearch-completion@example.com");
        assertThat(data.path("copyLinkEmail").path("sentAt").asText()).isNotBlank();

        assertThat(send(simulate(casePath, requester.token(), FRONTEND), 200)).isEqualTo(reply);
        assertThat(readCase(casePath, systemUpdateToken).path("data")).isEqualTo(data);
        assertThat(send(simulate(casePath, other.token(), FRONTEND), 404).path("code").asText())
            .isEqualTo("REQUEST_NOT_FOUND");
        assertThat(readCase(casePath, requester.token()).path("state").asText()).isEqualTo("Completed");

        var superuserToken = signIn(SUPERUSER_EMAIL, DivSearchDefinition.SUPERUSER_ACCESS_PROFILE);
        var events = readCaseView(casePath, superuserToken).path("events");
        List<String> eventIds = events.valueStream().map(event -> event.path("event_id").asText()).toList();
        assertThat(eventIds).filteredOn(id -> List.of(REQUEST_PAYMENT, RECORD_PAYMENT_SERVICE_REQUEST,
            RECORD_PAYMENT_ATTEMPT, RECORD_PAYMENT_SUCCESS, SEND_NOTIFICATION).contains(id))
            .containsExactlyInAnyOrder(REQUEST_PAYMENT, RECORD_PAYMENT_SERVICE_REQUEST, RECORD_PAYMENT_ATTEMPT,
                RECORD_PAYMENT_SUCCESS, SEND_NOTIFICATION);
        var expectedActors = Map.of(
            REQUEST_PAYMENT, requester.id(),
            RECORD_PAYMENT_SERVICE_REQUEST, systemUpdateUser.id(),
            RECORD_PAYMENT_ATTEMPT, systemUpdateUser.id(),
            RECORD_PAYMENT_SUCCESS, systemUpdateUser.id(),
            SEND_NOTIFICATION, systemUpdateUser.id());
        events.forEach(event -> {
            String actor = expectedActors.get(event.path("event_id").asText());
            if (actor != null) {
                assertThat(event.path("user_id").asText()).isEqualTo(actor);
            }
        });
    }

    @Test
    void resumesTheSameInProgressAttemptAndRejectsAnUnrelatedPayment() throws Exception {
        var requester = createCitizen("divsearch-resume-completion@example.com");
        var systemUpdateToken = signIn(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        String casePath = createAssignedDraft(systemUpdateToken, CASE_TYPE, requester);
        recordAndConfirmMatch(casePath, requester.token());
        String key = Hashing.sha256().hashString(reference(casePath) + ":" + requester.id(),
            StandardCharsets.UTF_8).toString();

        submitEvent(casePath, REQUEST_PAYMENT, requester.token(), Map.of(), 201);
        submitEvent(casePath, RECORD_PAYMENT_SERVICE_REQUEST, systemUpdateToken,
            Map.of("paymentServiceRequestReference", "CFTLIB-SR-" + key), 201);
        submitEvent(casePath, RECORD_PAYMENT_ATTEMPT, systemUpdateToken, Map.of("paymentReference", "CFTLIB-RC-" + key),
            201);
        send(simulate(casePath, requester.token(), FRONTEND), 200);
        var saved = readCase(casePath, systemUpdateToken).path("data");
        assertThat(saved.path("paymentReference").asText()).isEqualTo("CFTLIB-RC-" + key);
        assertThat(saved.path("paymentAttempts")).hasSize(1);

        String foreignPayment = createAssignedDraft(systemUpdateToken, CASE_TYPE, requester);
        recordAndConfirmMatch(foreignPayment, requester.token());
        submitEvent(foreignPayment, RECORD_PAYMENT_SERVICE_REQUEST, systemUpdateToken,
            Map.of("paymentServiceRequestReference", "OTHER-PAYMENT-SERVICE"), 201);
        var before = readCase(foreignPayment, systemUpdateToken).path("data");
        assertThat(send(simulate(foreignPayment, requester.token(), FRONTEND), 409).path("code").asText())
            .isEqualTo("REQUEST_CONFLICT");
        assertThat(readCase(foreignPayment, systemUpdateToken).path("data")).isEqualTo(before);
    }

    private HttpRequest simulate(String casePath, String token, String callingService) {
        return HttpRequest.newBuilder(URI.create("http://localhost:4013/drafts/"
            + reference(casePath) + "/simulate-payment-success"))
            .header("Authorization", "Bearer " + token)
            .header("ServiceAuthorization", generateDummyS2SToken(callingService))
            .POST(HttpRequest.BodyPublishers.noBody()).build();
    }

    private String reference(String casePath) {
        return casePath.substring("/cases/".length());
    }
}
