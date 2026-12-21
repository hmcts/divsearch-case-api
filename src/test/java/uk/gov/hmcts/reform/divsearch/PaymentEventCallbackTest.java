package uk.gov.hmcts.reform.divsearch;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import uk.gov.hmcts.ccd.sdk.api.callback.AboutToStartOrSubmitResponse;
import uk.gov.hmcts.ccd.sdk.runtime.CcdCallbackExecutor;
import uk.gov.hmcts.ccd.sdk.type.ListValue;
import uk.gov.hmcts.ccd.sdk.type.YesOrNo;
import uk.gov.hmcts.reform.ccd.client.model.CallbackRequest;
import uk.gov.hmcts.reform.ccd.client.model.CaseDetails;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentAttempt;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentData;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration.JURISDICTION;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition.CASE_TYPE;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RequestPayment.REQUEST_PAYMENT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentAttempt.RECORD_PAYMENT_ATTEMPT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentFailure.RECORD_PAYMENT_FAILURE;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentServiceRequest.RECORD_PAYMENT_SERVICE_REQUEST;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentSuccess.RECORD_PAYMENT_SUCCESS;

@SpringBootTest(properties = "divsearch.case-type-suffix=")
class PaymentEventCallbackTest {
    private static final String SERVICE_REQUEST = "SR-TEST";
    private static final String PREVIOUS = "RC-PREVIOUS";
    private static final String CURRENT = "RC-CURRENT";
    private static final String NEXT = "RC-NEXT";
    private static final String RECORDED_AT = "2024-02-01T08:30:00.000Z";
    private static final LocalDateTime INITIAL_TIMESTAMP = LocalDateTime.parse("2024-02-01T08:30:00");

    @Autowired
    private CcdCallbackExecutor callbacks;

    @Test
    void recordsAndReusesTheServiceRequestWithoutTrustingOtherSubmittedFields() {
        for (var saved : List.of(Map.<String, Object>of(), Map.<String, Object>of(
            "paymentServiceRequestReference", SERVICE_REQUEST))) {
            var payment = accepted(RECORD_PAYMENT_SERVICE_REQUEST, saved,
                Map.of("paymentServiceRequestReference", SERVICE_REQUEST, "paymentStatus", "success"));

            assertThat(payment.getPaymentServiceRequestReference()).isEqualTo(SERVICE_REQUEST);
            assertThat(payment.getPaymentStatus()).isNull();
        }
    }

    @Test
    void rejectsMissingOrReplacementServiceRequestReferences() {
        rejected(RECORD_PAYMENT_SERVICE_REQUEST, Map.of(),
            Map.of("paymentServiceRequestReference", " "), "A payment service request reference is required.");
        rejected(RECORD_PAYMENT_SERVICE_REQUEST, Map.of("paymentServiceRequestReference", SERVICE_REQUEST),
            Map.of("paymentServiceRequestReference", "SR-OTHER"),
            "The recorded payment service request cannot be replaced.");
    }

    @ParameterizedTest
    @CsvSource({"declined, true", "inProgress, false", "success, false"})
    void acceptsPaymentIntentOnlyWithoutAnActiveOrSuccessfulPayment(String status, boolean canRequest) {
        var saved = Map.<String, Object>of("paymentStatus", status, "paymentRequested", "No");
        if (canRequest) {
            var payment = accepted(REQUEST_PAYMENT, saved, Map.of());
            assertThat(payment.getPaymentRequested()).isEqualTo(YesOrNo.YES);
            assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.DECLINED);
        } else {
            rejected(REQUEST_PAYMENT, saved, Map.of("paymentStatus", "declined"),
                "Payment has already started for this request.");
        }
    }

    @Test
    void backfillsTheCurrentAttemptWhenAnOlderCaseReceivesItsFirstOutcome() {
        var payment = accepted(RECORD_PAYMENT_SUCCESS, Map.of(
            "paymentReference", CURRENT, "paymentStatus", "inProgress"), Map.of("paymentReference", CURRENT));

        assertThat(payment.getPaymentAttempts()).singleElement().satisfies(row -> {
            assertThat(row.getValue().getReference()).isEqualTo(CURRENT);
            assertThat(row.getValue().getStatus()).isEqualTo(PaymentStatus.SUCCESS);
            assertThat(row.getValue().getCreatedAt()).isAfter(INITIAL_TIMESTAMP);
            assertThat(row.getValue().getLastUpdatedAt()).isEqualTo(row.getValue().getCreatedAt());
        });
    }

    @Test
    void startsANewAttemptAgainstTheSavedServiceRequestAndKeepsPreviousRows() {
        var saved = savedAttempt("declined");
        var payment = accepted(RECORD_PAYMENT_ATTEMPT, saved, Map.of(
            "paymentReference", NEXT, "paymentServiceRequestReference", "SR-OTHER", "paymentAttempts", List.of()));

        assertThat(payment.getPaymentServiceRequestReference()).isEqualTo(SERVICE_REQUEST);
        assertThat(payment.getPaymentRequested()).isEqualTo(YesOrNo.NO);
        assertThat(payment.getPaymentReference()).isEqualTo(NEXT);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.IN_PROGRESS);
        assertThat(payment.getPaymentAttempts()).extracting(ListValue::getValue)
            .extracting(PaymentAttempt::getReference, PaymentAttempt::getStatus)
            .containsExactly(tuple(PREVIOUS, PaymentStatus.DECLINED), tuple(CURRENT, PaymentStatus.DECLINED),
                tuple(NEXT, PaymentStatus.IN_PROGRESS));
        assertThat(payment.getPaymentAttempts().getLast().getValue()).satisfies(attempt -> {
            assertThat(attempt.getCreatedAt()).isAfter(INITIAL_TIMESTAMP);
            assertThat(attempt.getLastUpdatedAt()).isEqualTo(attempt.getCreatedAt());
        });
    }

    @Test
    void replaysTheCurrentInProgressAttemptWithoutDuplicatingItOrChangingItsTimestamp() {
        var payment = accepted(RECORD_PAYMENT_ATTEMPT, savedAttempt("inProgress"), Map.of("paymentReference", CURRENT));

        assertThat(payment.getPaymentAttempts()).extracting(ListValue::getId).containsExactly(PREVIOUS, CURRENT);
        assertThat(payment.getPaymentAttempts().getLast().getValue().getLastUpdatedAt()).isEqualTo(INITIAL_TIMESTAMP);
        assertThat(payment.getPaymentReference()).isEqualTo(CURRENT);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.IN_PROGRESS);
    }

    @Test
    void backfillsAnOlderInProgressAttemptWhenItIsReplayed() {
        var payment = accepted(RECORD_PAYMENT_ATTEMPT,
            Map.of("paymentReference", CURRENT, "paymentServiceRequestReference", SERVICE_REQUEST,
                "paymentStatus", "inProgress"),
            Map.of("paymentReference", CURRENT));

        assertThat(payment.getPaymentAttempts()).singleElement().satisfies(row -> {
            assertThat(row.getValue().getReference()).isEqualTo(CURRENT);
            assertThat(row.getValue().getStatus()).isEqualTo(PaymentStatus.IN_PROGRESS);
        });
    }

    @ParameterizedTest
    @CsvSource({"inProgress, RC-NEXT", "success, RC-NEXT", "declined, RC-CURRENT", "declined, RC-PREVIOUS"})
    void rejectsAttemptConflicts(String status, String reference) {
        rejected(RECORD_PAYMENT_ATTEMPT, savedAttempt(status), Map.of("paymentReference", reference),
            "This update conflicts with the recorded payment attempt.");
    }

    @Test
    void rejectsAnAttemptUntilTheServiceRequestIsRecorded() {
        rejected(RECORD_PAYMENT_ATTEMPT, Map.of(), Map.of("paymentReference", CURRENT),
            "Record a payment service request before adding a payment.");
    }

    @ParameterizedTest
    @CsvSource({"record-payment-failure, declined, DECLINED", "record-payment-success, success, SUCCESS"})
    void recordsOutcomesOnTheMatchingRowOnlyAndReplaysAnIdenticalOutcome(
        String event, String statusId, PaymentStatus expected
    ) {
        var submitted = Map.<String, Object>of("paymentReference", CURRENT, "paymentStatus", statusId);
        var updated = accepted(event, savedAttempt("inProgress"), submitted);
        var replay = accepted(event, savedAttempt(statusId), submitted);

        for (var payment : List.of(updated, replay)) {
            assertThat(payment.getPaymentStatus()).isEqualTo(expected);
            assertThat(payment.getPaymentReference()).isEqualTo(CURRENT);
            assertThat(payment.getPaymentAttempts()).extracting(ListValue::getId).containsExactly(PREVIOUS, CURRENT);
            assertThat(payment.getPaymentAttempts().getFirst().getValue()).satisfies(attempt -> {
                assertThat(attempt.getReference()).isEqualTo(PREVIOUS);
                assertThat(attempt.getStatus()).isEqualTo(PaymentStatus.DECLINED);
                assertThat(attempt.getLastUpdatedAt()).isEqualTo(INITIAL_TIMESTAMP);
            });
            var current = payment.getPaymentAttempts().getLast().getValue();
            assertThat(current.getReference()).isEqualTo(CURRENT);
            assertThat(current.getStatus()).isEqualTo(expected);
            assertThat(current.getCreatedAt()).isEqualTo(INITIAL_TIMESTAMP);
        }
        assertThat(updated.getPaymentAttempts().getLast().getValue().getLastUpdatedAt()).isAfter(INITIAL_TIMESTAMP);
        assertThat(replay.getPaymentAttempts().getLast().getValue().getLastUpdatedAt()).isEqualTo(INITIAL_TIMESTAMP);
    }

    @ParameterizedTest
    @CsvSource({"inProgress, RC-PREVIOUS", "declined, RC-CURRENT"})
    void rejectsStaleOrConflictingSuccessfulOutcomes(String status, String reference) {
        rejected(RECORD_PAYMENT_SUCCESS, savedAttempt(status), Map.of("paymentReference", reference),
            "The verified payment must match the current payment attempt.");
    }

    @ParameterizedTest
    @CsvSource({"inProgress, RC-PREVIOUS", "success, RC-CURRENT", "error, RC-CURRENT"})
    void rejectsStaleOrConflictingUnsuccessfulOutcomes(String status, String reference) {
        rejected(RECORD_PAYMENT_FAILURE, savedAttempt(status),
            Map.of("paymentReference", reference, "paymentStatus", "declined"),
            "The payment failure must match the current payment attempt.");
    }

    @ParameterizedTest
    @CsvSource({"' ', declined", "RC-CURRENT, inProgress", "RC-CURRENT, success", "RC-CURRENT,"})
    void requiresAReferenceAndAConfirmedUnsuccessfulOutcome(String reference, String status) {
        var proposed = new HashMap<String, Object>();
        proposed.put("paymentReference", reference);
        proposed.put("paymentStatus", status);
        rejected(RECORD_PAYMENT_FAILURE, savedAttempt("inProgress"), proposed,
            "A payment reference and a confirmed unsuccessful outcome are required.");
    }

    @Test
    void requiresANonBlankVerifiedPaymentReference() {
        var submitted = new HashMap<String, Object>();
        submitted.put("paymentReference", null);
        rejected(RECORD_PAYMENT_SUCCESS, savedAttempt("inProgress"), submitted,
            "A verified payment reference is required.");
        rejected(RECORD_PAYMENT_SUCCESS, savedAttempt("inProgress"), Map.of("paymentReference", " "),
            "A verified payment reference is required.");
    }

    private Map<String, Object> savedAttempt(String status) {
        return Map.of("paymentReference", CURRENT, "paymentServiceRequestReference", SERVICE_REQUEST,
            "paymentStatus", status, "paymentRequested", "Yes",
            "paymentAttempts", List.of(attempt(PREVIOUS, "declined"), attempt(CURRENT, status)));
    }

    private Map<String, Object> attempt(String reference, String status) {
        return Map.of("id", reference, "value", Map.of("reference", reference, "status", status,
            "createdAt", RECORDED_AT, "lastUpdatedAt", RECORDED_AT));
    }

    private PaymentData accepted(String event, Map<String, Object> saved, Map<String, Object> submitted) {
        var response = submit(event, saved, submitted);
        assertThat(response.getErrors()).isNullOrEmpty();
        assertThat(response.getData()).isInstanceOf(DivSearchCaseData.class);
        return ((DivSearchCaseData) response.getData()).getPayment();
    }

    private void rejected(String event, Map<String, Object> saved, Map<String, Object> submitted, String error) {
        var response = submit(event, saved, submitted);
        assertThat(response.getErrors()).containsExactly(error);
        assertThat(response.getData()).isNull();
    }

    private AboutToStartOrSubmitResponse<?, ?> submit(
        String event, Map<String, Object> saved, Map<String, Object> submitted
    ) {
        return callbacks.aboutToSubmit(CallbackRequest.builder().eventId(event)
            .caseDetails(details(submitted))
            .caseDetailsBefore(details(saved))
            .build());
    }

    private CaseDetails details(Map<String, Object> data) {
        return CaseDetails.builder().caseTypeId(CASE_TYPE).jurisdiction(JURISDICTION)
            .state("AwaitingPayment").data(data).build();
    }
}
