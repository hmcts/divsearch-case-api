package uk.gov.hmcts.reform.divsearch.systemupdate.event;

import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.ccd.sdk.api.CCDConfig;
import uk.gov.hmcts.ccd.sdk.api.CaseDetails;
import uk.gov.hmcts.ccd.sdk.api.ConfigBuilder;
import uk.gov.hmcts.ccd.sdk.api.Permission;
import uk.gov.hmcts.ccd.sdk.api.callback.AboutToStartOrSubmitResponse;
import uk.gov.hmcts.ccd.sdk.type.YesOrNo;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentStatus;

@Component
public class RecordPaymentAttempt implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String RECORD_PAYMENT_ATTEMPT = "record-payment-attempt";

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(RECORD_PAYMENT_ATTEMPT)
            .forState(DivSearchState.AwaitingPayment)
            .name("Record payment attempt")
            .grant(Permission.CRU, DivSearchRole.SYSTEM_UPDATE)
            .grantHistoryOnly(DivSearchRole.SUPERUSER)
            .explicitGrants()
            .aboutToSubmitCallback(this::recordAttempt);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> recordAttempt(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        var response = AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder();
        var reference = details.getData().getPayment().getPaymentReference();
        if (!StringUtils.hasText(reference)) {
            return response.errors(List.of("A payment reference is required.")).build();
        }

        var saved = before.getData();
        var payment = saved.getPayment();
        if (!StringUtils.hasText(payment.getPaymentServiceRequestReference())) {
            return response.errors(List.of("Record a payment service request before adding a payment.")).build();
        }

        var currentStatus = payment.getPaymentStatus();
        boolean sameAttempt = reference.equals(payment.getPaymentReference());
        if (currentStatus == PaymentStatus.IN_PROGRESS && sameAttempt) {
            payment.recordCurrentPaymentStatus(PaymentStatus.IN_PROGRESS);
            return response.data(saved).build();
        }
        if (PaymentStatus.isInProgressOrSuccessful(currentStatus)
            || sameAttempt || payment.hasPaymentAttempt(reference)) {
            return response.errors(List.of("This update conflicts with the recorded payment attempt.")).build();
        }

        payment.startPaymentAttempt(reference);
        payment.setPaymentRequested(YesOrNo.NO);
        return response.data(saved).build();
    }
}
