package uk.gov.hmcts.reform.divsearch;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.google.common.hash.Hashing;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import uk.gov.hmcts.ccd.sdk.api.callback.AboutToStartOrSubmitResponse;
import uk.gov.hmcts.ccd.sdk.runtime.CcdCallbackExecutor;
import uk.gov.hmcts.ccd.sdk.type.YesOrNo;
import uk.gov.hmcts.reform.ccd.client.model.CallbackRequest;
import uk.gov.hmcts.reform.ccd.client.model.CaseDetails;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchOutcome;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentStatus;
import uk.gov.hmcts.reform.divsearch.ccd.model.Source;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.hmcts.reform.divsearch.citizen.event.CancelRequest.CANCEL_REQUEST;
import static uk.gov.hmcts.reform.divsearch.citizen.event.ConfirmCaseMatch.CONFIRM_CASE_MATCH;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RecordCaseSearch.RECORD_CASE_SEARCH;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentAttempt.RECORD_PAYMENT_ATTEMPT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.CreateDraft.CREATE_DRAFT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.SendNotification.SEND_NOTIFICATION;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration.JURISDICTION;

@SpringBootTest(
    properties = {
        "divsearch.case-type-suffix=",
        "divsearch.synthetic-lookup-error-reference=99999999999999"
    }
)
class DivSearchEventCallbackTest {
    private static final String SEARCH_ID = "20000000-0000-4000-8000-000000000000";
    private static final String OLDER_SEARCH_ID = "10000000-0000-4000-8000-000000000000";
    private static final String SAMPLE_REFERENCE = "12345678901234";
    private static final String PAYMENT_REFERENCE = "RC-TEST";
    private static final String SERVICE_REQUEST = "SR-TEST";
    private static final Map<String, String> SOURCE_CASE = Map.of("reference", "00001234567890", "source", "FAMILYMAN");
    private static final Map<String, String> COPY = Map.of(
        "document_url", "http://localhost:4455/cases/documents/copy-test",
        "document_binary_url", "http://localhost:4455/cases/documents/copy-test/binary",
        "document_filename", "copy.pdf"
    );
    private static final Map<String, String> SEND = Map.of(
        "sentTo", "requester@example.test",
        "sentAt", "2024-02-01T08:30:00.000Z"
    );
    private static final Map<String, Object> PAID_CASE = Map.of(
        "sourceCase", SOURCE_CASE,
        "paymentStatus", "success",
        "paymentServiceRequestReference", SERVICE_REQUEST,
        "paymentReference", PAYMENT_REFERENCE
    );

    @Autowired
    private CcdCallbackExecutor callbacks;

    @Test
    void searchRecordsTheServerResultEvenIfTheSubmittedDataClaimsAMatch() {
        String searchId = "20000000-0000-4000-8000-000000000000";
        var forgedMatch = Map.of("searchId", searchId, "outcome", "MATCHED", "sourceCase", SOURCE_CASE);
        Map<String, Object> submitted = Map.of(
            "caseSearchRequest", Map.of("searchId", searchId, "reference", "11111111111111"),
            "latestCaseSearch", forgedMatch,
            "caseSearches", List.of(Map.of("id", searchId, "value", forgedMatch))
        );

        AboutToStartOrSubmitResponse<?, ?> response = callbacks.aboutToSubmit(CallbackRequest.builder()
            .eventId(RECORD_CASE_SEARCH)
            .caseDetails(caseDetails("Draft", submitted))
            .caseDetailsBefore(caseDetails("Draft", Map.of()))
            .build());

        assertThat(response.getErrors()).isNullOrEmpty();
        assertThat(response.getData()).isInstanceOfSatisfying(DivSearchCaseData.class, data -> {
            assertThat(data.getCaseSearches()).singleElement()
                .satisfies(row -> assertThat(row.getValue().getOutcome()).isEqualTo(CaseSearchOutcome.NO_MATCH));
            assertThat(data.getLatestCaseSearch().getOutcome()).isEqualTo(CaseSearchOutcome.NO_MATCH);
            assertThat(data.getLatestCaseSearch().getSourceCase()).isNull();
            assertThat(data.getLatestCaseSearch().getReferenceDigest()).isNull();
            assertThat(data.getCaseSearchRequest()).isNull();
        });
    }

    @Test
    void appendsAMatchedSearchAndKeepsTheHistoryDigestOutOfTheLatestSearch() {
        var saved = searchHistory(OLDER_SEARCH_ID, "NO_MATCH", null);
        var response = draftCallback(RECORD_CASE_SEARCH, saved, Map.of(
            "caseSearchRequest", Map.of("searchId", SEARCH_ID, "reference", "1234-5678 901234")));

        assertThat(response.getErrors()).isNullOrEmpty();
        assertThat(response.getData()).isInstanceOfSatisfying(DivSearchCaseData.class, data -> {
            assertThat(data.getCaseSearches()).extracting(row -> row.getValue().getSearchId())
                .containsExactly(OLDER_SEARCH_ID, SEARCH_ID);
            var recorded = data.getCaseSearches().getLast().getValue();
            assertThat(recorded.getReferenceDigest()).isEqualTo(searchDigest());
            assertThat(recorded.getRecordedAt()).isNotNull();
            assertThat(recorded.getSourceCase().getReference()).isEqualTo(SAMPLE_REFERENCE);
            assertThat(recorded.getSourceCase().getSource()).isEqualTo(Source.FAMILYMAN);
            assertThat(data.getLatestCaseSearch().getOutcome()).isEqualTo(CaseSearchOutcome.MATCHED);
            assertThat(data.getLatestCaseSearch().getSourceCase().getReference()).isEqualTo(SAMPLE_REFERENCE);
            assertThat(data.getLatestCaseSearch().getReferenceDigest()).isNull();
            assertThat(data.getCaseSearchRequest()).isNull();
        });
    }

    @Test
    void recordsLookupFailureAndReplacesTheOldLatestMatch() {
        var response = draftCallback(RECORD_CASE_SEARCH, searchHistory(OLDER_SEARCH_ID, "MATCHED", SOURCE_CASE), Map.of(
            "caseSearchRequest", Map.of("searchId", SEARCH_ID, "reference", "99999999999999")));

        assertThat(response.getErrors()).isNullOrEmpty();
        assertThat(response.getData()).isInstanceOfSatisfying(DivSearchCaseData.class, data -> {
            assertThat(data.getCaseSearches()).hasSize(2);
            assertThat(data.getLatestCaseSearch().getOutcome()).isEqualTo(CaseSearchOutcome.ERROR);
            assertThat(data.getLatestCaseSearch().getSourceCase()).isNull();
        });
    }

    @ParameterizedTest
    @CsvSource(
        {"1234-5678901234, CASE_SEARCH_ALREADY_RECORDED", "11111111111111, This search ID has already been used."}
    )
    void distinguishesExactSearchReplayFromConflictingReuseOfTheId(String reference, String message) {
        var response = draftCallback(RECORD_CASE_SEARCH, searchHistory(SEARCH_ID, "MATCHED", SOURCE_CASE), Map.of(
            "caseSearchRequest", Map.of("searchId", SEARCH_ID, "reference", reference)));

        assertRejected(response, message);
    }

    @Test
    void rejectsInvalidSearchPayloadsIncludingAnOverlongReference() {
        String message = "Supply a valid search ID and case reference.";
        assertRejected(draftCallback(RECORD_CASE_SEARCH, Map.of(), Map.of()), message);
        assertRejected(draftCallback(RECORD_CASE_SEARCH, Map.of(),
            Map.of("caseSearchRequest", Map.of("searchId", SEARCH_ID, "reference", "1".repeat(65)))), message);
        assertRejected(draftCallback(RECORD_CASE_SEARCH, Map.of(),
            Map.of("caseSearchRequest", Map.of("searchId", SEARCH_ID, "reference", " - "))), message);
    }

    @Test
    void confirmsOnlyTheSavedMatchAndDoesNotTrustASubmittedSource() {
        var response = draftCallback(CONFIRM_CASE_MATCH, searchHistory(SEARCH_ID, "MATCHED", SOURCE_CASE),
            Map.of("confirmedSearchId", SEARCH_ID, "sourceCase",
                Map.of("reference", "untrusted", "source", "CCD_NFD")));

        assertThat(response.getErrors()).isNullOrEmpty();
        assertThat(response.getData()).isInstanceOfSatisfying(DivSearchCaseData.class, data -> {
            assertThat(data.getConfirmedSearchId()).isEqualTo(SEARCH_ID);
            assertThat(data.getSourceCase().getReference()).isEqualTo(SOURCE_CASE.get("reference"));
            assertThat(data.getSourceCase().getSource()).isEqualTo(Source.FAMILYMAN);
        });
    }

    @Test
    void rejectsConfirmationWhenTheLatestSearchIsMissingStaleOrUnsuccessful() {
        String message = "Confirm the latest successful case search before payment.";
        var submitted = Map.<String, Object>of("confirmedSearchId", SEARCH_ID);
        for (var saved : List.of(Map.<String, Object>of(),
            searchHistory(OLDER_SEARCH_ID, "MATCHED", SOURCE_CASE), searchHistory(SEARCH_ID, "NO_MATCH", null),
            searchHistory(SEARCH_ID, "MATCHED", Map.of("reference", " ", "source", "FAMILYMAN")),
            searchHistory(SEARCH_ID, "MATCHED", Map.of("reference", SAMPLE_REFERENCE)))) {
            assertRejected(draftCallback(CONFIRM_CASE_MATCH, saved, submitted), message);
        }
        assertRejected(draftCallback(CONFIRM_CASE_MATCH, searchHistory(SEARCH_ID, "MATCHED", SOURCE_CASE),
            Map.of()), message);
    }

    @Test
    void draftInitialisationAcceptsLegacyFieldsAndReplacesProgressAndDeliveryData() {
        var supplied = new HashMap<>(PAID_CASE);
        supplied.put("CaseAccessCategory", "DA_SEARCH_REQUESTER_ACTIVE");
        supplied.put("callbackMarker", "supplied-marker");
        supplied.put("matchedResultConfirmed", "Yes");
        supplied.put("paymentRequested", "Yes");
        supplied.put("paymentAttempts", List.of(Map.of("id", "supplied", "value", Map.of(
            "reference", PAYMENT_REFERENCE, "status", "success"))));
        supplied.put("copyDocument", COPY);
        supplied.put("copyLinkEmail", Map.of("sentTo", "requester@example.test"));
        supplied.putAll(searchHistory(SEARCH_ID, "MATCHED", SOURCE_CASE));
        supplied.put("caseSearchRequest", Map.of("searchId", SEARCH_ID, "reference", SAMPLE_REFERENCE));
        supplied.put("latestCaseSearch",
            Map.of("searchId", SEARCH_ID, "outcome", "MATCHED", "sourceCase", SOURCE_CASE));
        supplied.put("confirmedSearchId", SEARCH_ID);

        AboutToStartOrSubmitResponse<?, ?> response = callbacks.aboutToSubmit(CallbackRequest.builder()
            .eventId(CREATE_DRAFT)
            .caseDetails(caseDetails("Draft", supplied))
            .build());

        assertThat(response.getErrors()).isNullOrEmpty();
        assertThat(response.getData()).isInstanceOfSatisfying(DivSearchCaseData.class, data -> {
            assertThat(data.getCallbackMarker()).isEqualTo("callback-executed");
            assertThat(data.getSourceCase()).isNull();
            assertThat(data.getPayment().getPaymentRequested()).isNull();
            assertThat(data.getPayment().getPaymentStatus()).isNull();
            assertThat(data.getPayment().getPaymentServiceRequestReference()).isNull();
            assertThat(data.getPayment().getPaymentReference()).isNull();
            assertThat(data.getPayment().getPaymentAttempts()).isEmpty();
            assertThat(data.getCopyDocument()).isNull();
            assertThat(data.getCopyLinkEmail()).isNull();
            assertThat(data.getCaseSearches()).isEmpty();
            assertThat(data.getCaseSearchRequest()).isNull();
            assertThat(data.getLatestCaseSearch()).isNull();
            assertThat(data.getConfirmedSearchId()).isNull();
        });
    }

    @Test
    void cancellationPreservesSavedSourceAndFailedPaymentData() {
        var saved = new HashMap<>(PAID_CASE);
        saved.put("paymentStatus", "declined");
        saved.put("paymentRequested", "No");
        saved.put("paymentAttempts", List.of(Map.of("id", "saved-attempt", "value", Map.of(
            "reference", PAYMENT_REFERENCE, "status", "declined"))));
        Map<String, Object> submitted = Map.of(
            "sourceCase", Map.of("reference", "unexpected-source", "source", "CCD_NFD"),
            "paymentStatus", "success",
            "paymentServiceRequestReference", "unexpected-service-request",
            "paymentReference", "unexpected-payment",
            "paymentRequested", "Yes",
            "paymentAttempts", List.of()
        );

        var response = aboutToSubmit(CANCEL_REQUEST, saved, submitted);

        assertThat(response.getErrors()).isNullOrEmpty();
        assertThat(response.getData()).isInstanceOfSatisfying(DivSearchCaseData.class, data -> {
            assertThat(data.getSourceCase().getReference()).isEqualTo(SOURCE_CASE.get("reference"));
            assertThat(data.getSourceCase().getSource()).isEqualTo(Source.FAMILYMAN);
            assertThat(data.getPayment().getPaymentStatus()).isEqualTo(PaymentStatus.DECLINED);
            assertThat(data.getPayment().getPaymentServiceRequestReference()).isEqualTo(SERVICE_REQUEST);
            assertThat(data.getPayment().getPaymentReference()).isEqualTo(PAYMENT_REFERENCE);
            assertThat(data.getPayment().getPaymentRequested()).isEqualTo(YesOrNo.NO);
            assertThat(data.getPayment().getPaymentAttempts()).singleElement()
                .satisfies(attempt -> {
                    assertThat(attempt.getId()).isEqualTo("saved-attempt");
                    assertThat(attempt.getValue().getReference()).isEqualTo(PAYMENT_REFERENCE);
                    assertThat(attempt.getValue().getStatus()).isEqualTo(PaymentStatus.DECLINED);
                });
        });
    }

    @ParameterizedTest
    @CsvSource({"'', Yes", "declined, Yes", "inProgress, No", "success, No"})
    void rejectsCancellationBasedOnSavedPaymentAndIgnoresSubmittedPaymentFields(String status, String intent) {
        var saved = new HashMap<String, Object>();
        if (!status.isEmpty()) {
            saved.put("paymentStatus", status);
        }
        saved.put("paymentRequested", intent);
        var response = aboutToSubmit(CANCEL_REQUEST, saved,
            Map.of("paymentStatus", "declined", "paymentRequested", "No"));

        assertRejected(response, "This request has an unresolved or successful payment.");
    }

    @Test
    void rejectsBlankPaymentReferenceEvenWithARecordedServiceRequest() {
        var response = aboutToSubmit(RECORD_PAYMENT_ATTEMPT,
            Map.of("paymentServiceRequestReference", SERVICE_REQUEST), Map.of("paymentReference", " "));

        assertRejected(response, "A payment reference is required.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"document_url", "document_binary_url", "document_filename"})
    void rejectsACopyWithIncompleteDocumentDetails(String missingField) {
        var incompleteCopy = new HashMap<>(COPY);
        incompleteCopy.remove(missingField);

        var response = aboutToSubmit(SEND_NOTIFICATION, PAID_CASE, Map.of("copyDocument", incompleteCopy));

        assertRejected(response, "A stored copy document is required before sending the notification.");
    }

    @Test
    void rejectsNotificationWhenSavedSuccessHasNoPaymentReference() {
        var saved = new HashMap<>(PAID_CASE);
        saved.remove("paymentReference");

        var response = aboutToSubmit(SEND_NOTIFICATION, saved,
            Map.of("copyDocument", COPY, "paymentReference", PAYMENT_REFERENCE));

        assertRejected(response, "Verify payment before sending the notification.");
    }

    @Test
    void rejectsNotificationWhenTheSavedSourceIsMissing() {
        var saved = new HashMap<>(PAID_CASE);
        saved.remove("sourceCase");

        var response = aboutToSubmit(SEND_NOTIFICATION, saved, Map.of("copyDocument", COPY, "sourceCase", SOURCE_CASE));

        assertRejected(response,
            "A matched source case reference and source are required before sending the notification.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"absent", "sentAt", "sentTo"})
    void rejectsCompletionWithoutARecordedSend(String missing) {
        var incompleteSend = new HashMap<>(SEND);
        incompleteSend.remove(missing);
        var response = aboutToSubmit(SEND_NOTIFICATION, PAID_CASE,
            missing.equals("absent")
                ? Map.of("copyDocument", COPY)
                : Map.of("copyDocument", COPY, "copyLinkEmail", incompleteSend));

        assertRejected(response, "A recorded copy-link send is required to complete the request.");
    }

    @Test
    void recordsTheStoredCopyAndAcceptedSendAlongsideTheSavedPaymentAndSource() {
        var response = aboutToSubmit(SEND_NOTIFICATION, PAID_CASE, Map.of(
            "copyDocument", COPY, "copyLinkEmail", SEND, "paymentReference", "unexpected-payment-reference"));

        assertThat(response.getErrors()).isNullOrEmpty();
        assertThat(response.getData()).isInstanceOfSatisfying(DivSearchCaseData.class, data -> {
            assertThat(data.getCopyDocument().getUrl()).isEqualTo(COPY.get("document_url"));
            assertThat(data.getCopyDocument().getBinaryUrl()).isEqualTo(COPY.get("document_binary_url"));
            assertThat(data.getCopyDocument().getFilename()).isEqualTo(COPY.get("document_filename"));
            assertThat(data.getCopyLinkEmail().getSentTo()).isEqualTo(SEND.get("sentTo"));
            assertThat(data.getCopyLinkEmail().getSentAt()).isEqualTo(LocalDateTime.parse("2024-02-01T08:30:00"));
            assertThat(data.getPayment().getPaymentStatus()).isEqualTo(PaymentStatus.SUCCESS);
            assertThat(data.getPayment().getPaymentReference()).isEqualTo(PAYMENT_REFERENCE);
            assertThat(data.getSourceCase().getReference()).isEqualTo(SOURCE_CASE.get("reference"));
        });
    }

    private AboutToStartOrSubmitResponse<?, ?> aboutToSubmit(String event, Map<String, Object> saved,
        Map<String, Object> supplied) {
        var submitted = new HashMap<>(saved);
        submitted.putAll(supplied);
        return callbacks.aboutToSubmit(CallbackRequest.builder()
            .eventId(event)
            .caseDetails(caseDetails("AwaitingPayment", submitted))
            .caseDetailsBefore(caseDetails("AwaitingPayment", saved))
            .build());
    }

    private AboutToStartOrSubmitResponse<?, ?> draftCallback(
        String event, Map<String, Object> saved, Map<String, Object> submitted
    ) {
        return callbacks.aboutToSubmit(CallbackRequest.builder().eventId(event)
            .caseDetails(caseDetails("Draft", submitted))
            .caseDetailsBefore(caseDetails("Draft", saved))
            .build());
    }

    private Map<String, Object> searchHistory(String id, String outcome, Map<String, String> source) {
        var row = new HashMap<String, Object>();
        row.put("searchId", id);
        row.put("outcome", outcome);
        row.put("sourceCase", source);
        row.put("referenceDigest", searchDigest());
        return Map.of("caseSearches", List.of(Map.of("id", id, "value", row)));
    }

    private String searchDigest() {
        return Hashing.sha256().hashString(SEARCH_ID + ":" + SAMPLE_REFERENCE, StandardCharsets.UTF_8).toString();
    }

    private CaseDetails caseDetails(String state, Map<String, Object> data) {
        return CaseDetails.builder()
            .caseTypeId(DivSearchDefinition.CASE_TYPE)
            .jurisdiction(JURISDICTION)
            .state(state)
            .data(data)
            .build();
    }

    private void assertRejected(AboutToStartOrSubmitResponse<?, ?> response, String message) {
        assertThat(response.getErrors()).containsExactly(message);
        assertThat(response.getData()).isNull();
    }
}
