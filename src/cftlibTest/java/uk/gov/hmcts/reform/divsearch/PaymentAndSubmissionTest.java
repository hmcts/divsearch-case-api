package uk.gov.hmcts.reform.divsearch;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.rse.ccd.lib.Database;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration.JURISDICTION;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.SUPERUSER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.REQUESTER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.LocalCcdConfiguration.SYSTEM_UPDATE_EMAIL;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentAttempt.RECORD_PAYMENT_ATTEMPT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.CreateDraft.CREATE_DRAFT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentServiceRequest.RECORD_PAYMENT_SERVICE_REQUEST;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentSuccess.RECORD_PAYMENT_SUCCESS;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RequestPayment.REQUEST_PAYMENT;
import static uk.gov.hmcts.reform.divsearch.citizen.event.ConfirmCaseMatch.CONFIRM_CASE_MATCH;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentFailure.RECORD_PAYMENT_FAILURE;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.SendNotification.SEND_NOTIFICATION;

class PaymentAndSubmissionTest extends DivSearchCftlibTest {
    private static final String CDAM_DOCUMENTS = "http://localhost:4455/cases/documents";
    private static final String SERVICE_REQUEST = "SR-TEST-1234";
    private static final String VERIFIED_PAYMENT = "RC-TEST-1234";
    private static final String TEST_COPY = "Synthetic DA Search copy";

    @Test
    void completesOnlyWithVerifiedPaymentAStoredCopyAndARecordedSend() throws Exception {
        String systemUpdateToken = signIn(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        var requester = createCitizen("divsearch-submitted-discovery@example.com");
        final String caseType = DivSearchDefinition.caseTypeId(System.getenv("DIVSEARCH_CASE_TYPE_SUFFIX"));
        HttpRequest draft = HttpRequest.newBuilder(URI.create("http://localhost:4013/drafts"))
            .header("Authorization", "Bearer " + requester.token())
            .header("ServiceAuthorization", generateDummyS2SToken("divsearch_frontend"))
            .POST(HttpRequest.BodyPublishers.noBody()).build();
        String casePath = "/cases/" + send(draft, 201).path("caseReference").asText();
        final String assignmentId = creatorAssignmentId(casePath, requester.id(), systemUpdateToken);
        assertRequesterReads(casePath, requester.token(), "Draft");

        var missingSource = submitEvent(casePath, CONFIRM_CASE_MATCH, requester.token(),
            Map.of("confirmedSearchId", "20000000-0000-4000-8000-000000000000"), 422);
        assertThat(missingSource.toString()).contains("Confirm the latest successful case search");
        assertThat(readCase(casePath, systemUpdateToken).path("state").asText()).isEqualTo("Draft");

        recordAndConfirmMatch(casePath, requester.token());
        JsonNode paymentReady = readCase(casePath, systemUpdateToken);
        assertThat(paymentReady.path("state").asText()).isEqualTo("AwaitingPayment");
        assertRequesterReads(casePath, requester.token(), "AwaitingPayment");
        assertThat(paymentReady.path("data").hasNonNull("paymentStatus")).isFalse();
        assertThat(paymentReady.path("data").hasNonNull("paymentServiceRequestReference")).isFalse();
        assertThat(paymentReady.path("data").hasNonNull("paymentReference")).isFalse();
        assertThat(paymentReady.path("data").path("paymentAttempts")).isEmpty();
        assertMatchedSource(paymentReady);
        assertDenied(startEvent(casePath, RECORD_PAYMENT_SERVICE_REQUEST, requester.token()));
        assertDenied(startEvent(casePath, RECORD_PAYMENT_ATTEMPT, requester.token()));
        assertDenied(startEvent(casePath, RECORD_PAYMENT_FAILURE, requester.token()));
        assertDenied(startEvent(casePath, RECORD_PAYMENT_SUCCESS, requester.token()));
        assertDenied(startEvent(casePath, SEND_NOTIFICATION, requester.token()));
        assertDenied(startEvent(casePath, REQUEST_PAYMENT, systemUpdateToken));
        submitEvent(casePath, REQUEST_PAYMENT, requester.token(), Map.of(), 201);
        assertThat(readCase(casePath, systemUpdateToken).path("data").path("paymentRequested").asText())
            .isEqualTo("Yes");
        assertWrongState(startEvent(casePath, CONFIRM_CASE_MATCH, requester.token()));
        assertMatchedSource(readCase(casePath, systemUpdateToken));

        Map<String, String> copy = uploadCopy(systemUpdateToken, caseType);
        JsonNode unpaid = submitEvent(casePath, SEND_NOTIFICATION, systemUpdateToken, Map.of("copyDocument", copy),
            422);
        assertThat(unpaid.toString()).contains("Verify payment before sending");

        recordServiceRequest(casePath, systemUpdateToken, SERVICE_REQUEST, 201);
        addPayment(casePath, systemUpdateToken, VERIFIED_PAYMENT, 201);
        JsonNode requesterProgress = readCase(casePath, requester.token()).path("data");
        assertThat(requesterProgress.path("paymentStatus").asText()).isEqualTo("inProgress");
        assertThat(requesterProgress.path("paymentRequested").asText()).isEqualTo("No");
        assertThat(requesterProgress.path("sourceCase").path("reference").asText())
            .isEqualTo(MATCHED_SOURCE.get("reference"));
        assertThat(requesterProgress.hasNonNull("paymentServiceRequestReference")).isFalse();
        assertThat(requesterProgress.hasNonNull("paymentReference")).isFalse();
        assertThat(requesterProgress.hasNonNull("paymentAttempts")).isFalse();
        submitEvent(casePath, REQUEST_PAYMENT, requester.token(), Map.of(), 422);
        recordFailure(casePath, systemUpdateToken, VERIFIED_PAYMENT, "success", 422);
        submitEvent(casePath, RECORD_PAYMENT_SUCCESS, systemUpdateToken, Map.of("paymentReference", VERIFIED_PAYMENT),
            201);
        var badCopy = submitEvent(casePath, SEND_NOTIFICATION, systemUpdateToken, Map.of(), 422);
        assertThat(badCopy.toString()).contains("A stored copy document is required");
        JsonNode paidRequest = readCase(casePath, systemUpdateToken);
        assertAwaitingPayment(paidRequest, "success");
        awaitActiveDraft(requester.token(), "/paymentStatus", "success");
        assertThat(paidRequest.path("data").path("paymentServiceRequestReference").asText()).isEqualTo(SERVICE_REQUEST);
        assertThat(paidRequest.path("data").path("paymentReference").asText()).isEqualTo(VERIFIED_PAYMENT);
        assertMatchedSource(paidRequest);
        submitEvent(casePath, REQUEST_PAYMENT, requester.token(), Map.of(), 422);
        JsonNode paidHistory = paidRequest.path("data").path("paymentAttempts");
        assertThat(paidHistory).hasSize(1);
        assertPaymentAttempt(paidHistory.path(0), VERIFIED_PAYMENT, "success");

        submitEvent(casePath, RECORD_PAYMENT_SUCCESS, systemUpdateToken, Map.of("paymentReference", VERIFIED_PAYMENT),
            201);
        var differentPayment = submitEvent(casePath, RECORD_PAYMENT_SUCCESS, systemUpdateToken,
            Map.of("paymentReference", "other"), 422);
        assertThat(differentPayment.toString())
            .contains("The verified payment must match the current payment attempt.");
        recordFailure(casePath, systemUpdateToken, VERIFIED_PAYMENT, "timedOut", 422);
        addPayment(casePath, systemUpdateToken, "RC-EXTRA", 422);
        JsonNode retriedRequest = readCase(casePath, systemUpdateToken);
        assertAwaitingPayment(retriedRequest, "success");
        assertThat(retriedRequest.path("data").path("paymentAttempts")).isEqualTo(paidHistory);

        var missingSend = submitEvent(casePath, SEND_NOTIFICATION, systemUpdateToken, Map.of("copyDocument", copy),
            422);
        assertThat(missingSend.toString()).contains("A recorded copy-link send is required");
        assertAwaitingPayment(readCase(casePath, systemUpdateToken), "success");
        var sendRecord = Map.of("sentTo", "divsearch-submitted-discovery@example.com", "sentAt", "2026-01-01T12:00:00");
        submitEvent(casePath, SEND_NOTIFICATION, systemUpdateToken,
            Map.of("copyDocument", copy, "copyLinkEmail", sendRecord, "paymentAttempts", List.of()), 404);
        assertThat(readCase(casePath, systemUpdateToken).path("data").path("paymentAttempts")).isEqualTo(paidHistory);
        JsonNode startedSubmission = send(startEvent(casePath, SEND_NOTIFICATION, systemUpdateToken), 200);
        final HttpRequest submission = submitEventRequest(casePath, SEND_NOTIFICATION, systemUpdateToken,
            startedSubmission,
            Map.of("copyDocument", copy, "copyLinkEmail", sendRecord, "paymentServiceRequestReference", "SR-OTHER",
                "sourceCase", Map.of("reference", "other-case", "source", "CCD_NFD")));
        send(submission, 201);
        JsonNode submitted = readCase(casePath, systemUpdateToken);
        assertThat(submitted.path("state").asText()).isEqualTo("Completed");
        assertThat(submitted.path("data").path("paymentServiceRequestReference").asText()).isEqualTo(SERVICE_REQUEST);
        assertThat(submitted.path("data").path("paymentReference").asText()).isEqualTo(VERIFIED_PAYMENT);
        assertThat(submitted.path("data").path("paymentAttempts")).isEqualTo(paidHistory);
        assertMatchedSource(submitted);
        assertThat(submitted.path("data").path("copyLinkEmail").path("sentTo").asText())
            .isEqualTo(sendRecord.get("sentTo"));
        assertThat(submitted.path("data").path("copyLinkEmail").path("sentAt").asText())
            .startsWith(sendRecord.get("sentAt"));
        JsonNode savedCopy = submitted.path("data").path("copyDocument");
        assertThat(savedCopy.path("document_url").asText()).isEqualTo(copy.get("document_url"));
        assertThat(savedCopy.path("document_binary_url").asText()).isEqualTo(copy.get("document_binary_url"));
        assertThat(savedCopy.path("document_filename").asText()).isEqualTo("copy.txt");
        assertCopyDownload(savedCopy, systemUpdateToken);
        assertThat(creatorAssignmentId(casePath, requester.id(), systemUpdateToken)).isEqualTo(assignmentId);
        assertDenied(ccdRequest(casePath, "case", requester.token()).GET().build());
        assertDenied(ccdRequest("/internal" + casePath, "ui-case-view", requester.token()).GET().build());
        var status = HttpRequest.newBuilder(URI.create("http://localhost:4013/drafts/"
            + casePath.substring("/cases/".length())))
            .header("Authorization", "Bearer " + requester.token())
            .header("ServiceAuthorization", generateDummyS2SToken("divsearch_frontend"))
            .GET().build();
        assertThat(send(status, 404).path("code").asText()).isEqualTo("REQUEST_NOT_FOUND");
        awaitNoActiveDraft(requester.token());
        assertWrongState(startEvent(casePath, REQUEST_PAYMENT, requester.token()));
        assertDenied(cdamRequest(copyBinaryUrl(savedCopy), requester.token()).GET().build());
        assertWrongState(startEvent(casePath, SEND_NOTIFICATION, systemUpdateToken));
        assertDenied(submission);
        var afterRejectedResubmission = readCase(casePath, systemUpdateToken);
        assertThat(afterRejectedResubmission.path("state")).isEqualTo(submitted.path("state"));
        assertThat(afterRejectedResubmission.path("data")).isEqualTo(submitted.path("data"));

        String superuserToken = signIn(SUPERUSER_EMAIL, DivSearchDefinition.SUPERUSER_ACCESS_PROFILE);
        JsonNode superuserData = readCase(casePath, superuserToken).path("data");
        assertThat(superuserData.path("paymentStatus").asText()).isEqualTo("success");
        assertThat(superuserData.hasNonNull("paymentServiceRequestReference")).isFalse();
        assertThat(superuserData.hasNonNull("paymentReference")).isFalse();
        assertThat(superuserData.hasNonNull("paymentAttempts")).isFalse();
        assertThat(superuserData.hasNonNull("copyDocument")).isFalse();
        assertThat(superuserData.path("copyLinkEmail").path("sentTo").asText()).isEqualTo(sendRecord.get("sentTo"));
        assertThat(superuserData.path("sourceCase").path("reference").asText())
            .isEqualTo(MATCHED_SOURCE.get("reference"));
        assertSuperuserView(casePath, superuserToken);
    }

    @Test
    void keepsAnUnconfirmedPaymentInProgressAndAllowsRetryAfterAConfirmedFailure() throws Exception {
        String systemUpdateToken = signIn(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        var requester = signInIdentity(REQUESTER_EMAIL, "caseworker");
        String caseType = DivSearchDefinition.caseTypeId(System.getenv("DIVSEARCH_CASE_TYPE_SUFFIX"));
        String casePath = createAssignedDraft(systemUpdateToken, caseType, requester);
        recordAndConfirmMatch(casePath, requester.token());
        submitEvent(casePath, REQUEST_PAYMENT, requester.token(), Map.of(), 201);

        String superuserToken = signIn(SUPERUSER_EMAIL, DivSearchDefinition.SUPERUSER_ACCESS_PROFILE);
        var denied = client.send(startEvent(casePath, RECORD_PAYMENT_SERVICE_REQUEST, superuserToken),
            HttpResponse.BodyHandlers.ofString());
        assertThat(denied.statusCode()).isIn(403, 404);
        var missingRequest = addPayment(casePath, systemUpdateToken, "RC-FIRST", 422);
        assertThat(missingRequest.toString()).contains("Record a payment service request before adding a payment");
        recordServiceRequest(casePath, systemUpdateToken, "", 422);
        recordServiceRequest(casePath, systemUpdateToken, SERVICE_REQUEST, 201);
        recordServiceRequest(casePath, systemUpdateToken, SERVICE_REQUEST, 201);

        addPayment(casePath, systemUpdateToken, "RC-FIRST", 201);
        JsonNode firstAttemptSaved = readCase(casePath, systemUpdateToken).path("data");
        var differentRequest = recordServiceRequest(casePath, systemUpdateToken, "SR-OTHER", 422);
        assertThat(differentRequest.toString()).contains("The recorded payment service request cannot be replaced");
        JsonNode afterRejectedReplacement = readCase(casePath, systemUpdateToken).path("data");
        assertThat(afterRejectedReplacement.path("paymentServiceRequestReference").asText()).isEqualTo(SERVICE_REQUEST);
        assertThat(afterRejectedReplacement).isEqualTo(firstAttemptSaved);
        JsonNode first = afterRejectedReplacement.path("paymentAttempts").path(0);
        assertPaymentAttempt(first, "RC-FIRST", "inProgress");
        assertThat(first.path("value").path("lastUpdatedAt")).isEqualTo(first.path("value").path("createdAt"));
        // A status lookup timeout has no confirmed outcome, so the existing attempt stays in progress.
        addPayment(casePath, systemUpdateToken, "RC-FIRST", 201);
        recordFailure(casePath, systemUpdateToken, "RC-FIRST", "inProgress", 422);
        addPayment(casePath, systemUpdateToken, "RC-SECOND", 422);
        JsonNode unconfirmed = readCase(casePath, systemUpdateToken);
        assertAwaitingPayment(unconfirmed, "inProgress");
        assertThat(unconfirmed.path("data").path("paymentAttempts")).containsExactly(first);

        recordFailure(casePath, systemUpdateToken, "RC-FIRST", "timedOut", 201);
        recordFailure(casePath, systemUpdateToken, "RC-FIRST", "timedOut", 201);
        JsonNode failed = readCase(casePath, systemUpdateToken);
        assertAwaitingPayment(failed, "timedOut");
        JsonNode failedHistory = failed.path("data").path("paymentAttempts");
        assertThat(failedHistory).hasSize(1);
        JsonNode timedOut = failedHistory.path(0);
        assertPaymentAttempt(timedOut, "RC-FIRST", "timedOut");
        assertThat(timedOut.path("id")).isEqualTo(first.path("id"));
        assertThat(timedOut.path("value").path("createdAt")).isEqualTo(first.path("value").path("createdAt"));
        var conflictingFailure = recordFailure(casePath, systemUpdateToken, "RC-FIRST", "declined", 422);
        assertThat(conflictingFailure.toString())
            .contains("The payment failure must match the current payment attempt");
        var successAfterFailure = submitEvent(casePath, RECORD_PAYMENT_SUCCESS, systemUpdateToken,
            Map.of("paymentReference", "RC-FIRST"), 422);
        assertThat(successAfterFailure.toString())
            .contains("The verified payment must match the current payment attempt");
        JsonNode afterRejectedOutcomes = readCase(casePath, systemUpdateToken);
        assertAwaitingPayment(afterRejectedOutcomes, "timedOut");
        assertThat(afterRejectedOutcomes.path("data").path("paymentAttempts")).isEqualTo(failedHistory);
        submitEvent(casePath, REQUEST_PAYMENT, requester.token(), Map.of(), 201);
        JsonNode requestedRetry = readCase(casePath, systemUpdateToken).path("data");
        assertThat(requestedRetry.path("paymentRequested").asText()).isEqualTo("Yes");
        assertThat(requestedRetry.path("paymentAttempts")).isEqualTo(failedHistory);
        addPayment(casePath, systemUpdateToken, "RC-FIRST", 422);
        addPayment(casePath, systemUpdateToken, "RC-SECOND", 201);
        recordFailure(casePath, systemUpdateToken, "RC-FIRST", "timedOut", 422);
        submitEvent(casePath, RECORD_PAYMENT_SUCCESS, systemUpdateToken, Map.of("paymentReference", "RC-FIRST"), 422);
        var latest = readCase(casePath, systemUpdateToken);
        assertAwaitingPayment(latest, "inProgress");
        assertThat(latest.path("data").path("paymentServiceRequestReference").asText()).isEqualTo(SERVICE_REQUEST);
        assertThat(latest.path("data").path("paymentReference").asText()).isEqualTo("RC-SECOND");
        JsonNode retryHistory = latest.path("data").path("paymentAttempts");
        assertThat(retryHistory).hasSize(2);
        assertThat(retryHistory.path(0)).isEqualTo(timedOut);
        assertPaymentAttempt(retryHistory.path(1), "RC-SECOND", "inProgress");

        recordFailure(casePath, systemUpdateToken, "RC-SECOND", "declined", 201);
        addPayment(casePath, systemUpdateToken, "RC-FIRST", 422);
        addPayment(casePath, systemUpdateToken, "RC-THIRD", 201);
        submitEvent(casePath, RECORD_PAYMENT_SUCCESS, systemUpdateToken, Map.of("paymentReference", "RC-THIRD"), 201);
        JsonNode successful = readCase(casePath, systemUpdateToken);
        assertAwaitingPayment(successful, "success");
        assertThat(successful.path("data").path("paymentServiceRequestReference").asText()).isEqualTo(SERVICE_REQUEST);
        assertThat(successful.path("data").path("paymentReference").asText()).isEqualTo("RC-THIRD");
        JsonNode history = successful.path("data").path("paymentAttempts");
        assertThat(history).hasSize(3);
        assertThat(history.path(0)).isEqualTo(timedOut);
        assertPaymentAttempt(history.path(1), "RC-SECOND", "declined");
        assertPaymentAttempt(history.path(2), "RC-THIRD", "success");
    }

    @Test
    void retriesAnOlderCaseWithoutPaymentHistoryAndRetainsBothAttempts() throws Exception {
        String systemUpdateToken = signIn(SYSTEM_UPDATE_EMAIL, DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE);
        var requester = signInIdentity(REQUESTER_EMAIL, "caseworker");
        String caseType = DivSearchDefinition.caseTypeId(System.getenv("DIVSEARCH_CASE_TYPE_SUFFIX"));
        String casePath = createAssignedDraft(systemUpdateToken, caseType, requester);
        recordAndConfirmMatch(casePath, requester.token());
        submitEvent(casePath, REQUEST_PAYMENT, requester.token(), Map.of(), 201);
        recordServiceRequest(casePath, systemUpdateToken, SERVICE_REQUEST, 201);
        addPayment(casePath, systemUpdateToken, "RC-LEGACY", 201);
        recordFailure(casePath, systemUpdateToken, "RC-LEGACY", "declined", 201);

        // Reproduce the persisted shape of a case saved before payment attempt history existed.
        try (var connection = cftlib().getConnection(Database.Datastore);
            var update = connection.prepareStatement("""
                 UPDATE case_data SET data = data - 'paymentAttempts'
                 WHERE case_type_id = ? AND reference = ? AND jsonb_exists(data, 'paymentAttempts')
                 """)) {
            update.setString(1, caseType);
            update.setLong(2, Long.parseLong(casePath.substring("/cases/".length())));
            assertThat(update.executeUpdate()).isEqualTo(1);
        }

        var olderCase = readCase(casePath, systemUpdateToken);
        assertAwaitingPayment(olderCase, "declined");
        assertThat(olderCase.path("data").has("paymentAttempts")).isFalse();
        assertThat(olderCase.path("data").path("paymentReference").asText()).isEqualTo("RC-LEGACY");
        assertThat(olderCase.path("data").path("paymentServiceRequestReference").asText()).isEqualTo(SERVICE_REQUEST);

        submitEvent(casePath, REQUEST_PAYMENT, requester.token(), Map.of(), 201);
        addPayment(casePath, systemUpdateToken, "RC-RETRY", 201);

        var retried = readCase(casePath, systemUpdateToken);
        assertAwaitingPayment(retried, "inProgress");
        var saved = retried.path("data");
        assertThat(saved.path("paymentServiceRequestReference").asText()).isEqualTo(SERVICE_REQUEST);
        assertThat(saved.path("paymentReference").asText()).isEqualTo("RC-RETRY");
        assertThat(saved.path("paymentRequested").asText()).isEqualTo("No");
        var history = saved.path("paymentAttempts");
        assertThat(history).hasSize(2);
        assertPaymentAttempt(history.path(0), "RC-LEGACY", "declined");
        assertPaymentAttempt(history.path(1), "RC-RETRY", "inProgress");
    }

    private String creatorAssignmentId(String casePath, String requesterId, String systemUpdateToken) throws Exception {
        String caseReference = casePath.substring("/cases/".length());
        HttpRequest request = HttpRequest.newBuilder(
            URI.create("http://localhost:4096/am/role-assignments/actors/" + requesterId))
            .header("Authorization", "Bearer " + systemUpdateToken)
            .header("ServiceAuthorization", generateDummyS2SToken("ccd_data"))
            .GET().build();
        JsonNode grants = send(request, 200).path("roleAssignmentResponse");
        for (JsonNode grant : grants) {
            if ("CASE".equals(grant.path("roleType").asText())
                && DivSearchDefinition.CREATOR_ACCESS_PROFILE.equals(grant.path("roleName").asText())
                && caseReference.equals(grant.path("attributes").path("caseId").asText())) {
                String id = grant.path("id").asText();
                assertThat(id).isNotBlank();
                return id;
            }
        }
        throw new AssertionError("No case-scoped CREATOR assignment for " + casePath + "; role count=" + grants.size());
    }

    private void assertRequesterReads(String casePath, String token, String state) throws Exception {
        JsonNode direct = readCase(casePath, token);
        assertThat(direct.path("state").asText()).isEqualTo(state);
        JsonNode view = readCaseView(casePath, token);
        assertThat(view.path("state").path("id").asText()).isEqualTo(state);
        assertThat(view.path("case_id").asText()).isEqualTo(direct.path("id").asText());
    }

    private JsonNode recordServiceRequest(String casePath, String token, String reference, int expectedStatus)
        throws Exception {
        return submitEvent(casePath, RECORD_PAYMENT_SERVICE_REQUEST, token,
            Map.of("paymentServiceRequestReference", reference), expectedStatus);
    }

    private JsonNode addPayment(String casePath, String token, String reference, int expectedStatus) throws Exception {
        return submitEvent(casePath, RECORD_PAYMENT_ATTEMPT, token, Map.of("paymentReference", reference),
            expectedStatus);
    }

    private JsonNode recordFailure(String casePath, String token, String reference, String status, int expectedStatus)
        throws Exception {
        return submitEvent(casePath, RECORD_PAYMENT_FAILURE, token,
            Map.of("paymentReference", reference, "paymentStatus", status), expectedStatus);
    }

    private void assertAwaitingPayment(JsonNode saved, String status) {
        assertThat(saved.path("state").asText()).isEqualTo("AwaitingPayment");
        assertThat(saved.path("data").path("paymentStatus").asText()).isEqualTo(status);
    }

    private void assertPaymentAttempt(JsonNode row, String reference, String status) {
        assertThat(row.path("id").asText()).isNotBlank();
        JsonNode attempt = row.path("value");
        assertThat(attempt.path("reference").asText()).isEqualTo(reference);
        assertThat(attempt.path("status").asText()).isEqualTo(status);
        Instant created = Instant.parse(attempt.path("createdAt").asText());
        assertThat(Instant.parse(attempt.path("lastUpdatedAt").asText())).isAfterOrEqualTo(created);
    }

    private void assertMatchedSource(JsonNode saved) {
        JsonNode sourceCase = saved.path("data").path("sourceCase");
        assertThat(sourceCase.path("reference").asText()).isEqualTo(MATCHED_SOURCE.get("reference"));
        assertThat(sourceCase.path("source").asText()).isEqualTo(MATCHED_SOURCE.get("source"));
    }

    private Map<String, String> uploadCopy(String token, String caseType) throws Exception {
        String boundary = UUID.randomUUID().toString();
        var body = new StringBuilder();
        Map.of("classification", "PUBLIC", "caseTypeId", caseType, "jurisdictionId", JURISDICTION)
            .forEach((key, value) -> body.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"").append(key).append("\"\r\n\r\n")
                .append(value).append("\r\n"));
        body.append("--").append(boundary).append("\r\n")
            .append("Content-Disposition: form-data; name=\"files\"; filename=\"copy.txt\"\r\n")
            .append("Content-Type: text/plain\r\n\r\n").append(TEST_COPY)
            .append("\r\n--").append(boundary).append("--\r\n");
        JsonNode document = send(cdamRequest(CDAM_DOCUMENTS, token)
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), 200)
            .path("documents").path(0);
        JsonNode links = document.path("_links");
        var copy = new HashMap<>(Map.of(
            "document_url", links.path("self").path("href").asText(),
            "document_binary_url", links.path("binary").path("href").asText(),
            "document_filename", document.path("originalDocumentName").asText()
        ));
        if (document.hasNonNull("hashToken")) {
            copy.put("document_hash", document.path("hashToken").asText());
        }
        return copy;
    }

    private void assertCopyDownload(JsonNode copy, String token) throws Exception {
        var result = client.send(cdamRequest(copyBinaryUrl(copy), token).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
        assertThat(result.body()).isEqualTo(TEST_COPY);
    }

    private String copyBinaryUrl(JsonNode copy) {
        String url = copy.path("document_url").asText();
        String id = url.substring(url.lastIndexOf('/') + 1);
        return CDAM_DOCUMENTS + "/" + id + "/binary";
    }

    private HttpRequest.Builder cdamRequest(String url, String token) {
        return HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(45))
            .header("Authorization", "Bearer " + token)
            .header("ServiceAuthorization", generateDummyS2SToken("xui_webapp"));
    }

    private void assertSuperuserView(String casePath, String token) throws Exception {
        JsonNode view = readCaseView(casePath, token);
        assertThat(view.path("triggers")).isEmpty();
        assertThat(view.path("tabs")).anySatisfy(tab -> {
            assertThat(tab.path("label").asText()).isEqualTo("History");
            assertThat(tab.path("fields")).extracting(field -> field.path("id").asText()).contains("caseHistory");
        }).anySatisfy(tab -> {
            assertThat(tab.path("label").asText()).isEqualTo("Case details");
            assertThat(tab.path("fields")).extracting(field -> field.path("id").asText())
                .containsExactlyInAnyOrder("callbackMarker", "sourceCase", "copyLinkEmail", "paymentStatus");
        });
        assertThat(view.path("events")).extracting(event -> event.path("event_id").asText())
            .contains(CREATE_DRAFT, SEND_NOTIFICATION);
    }
}
