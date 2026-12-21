package uk.gov.hmcts.reform.divsearch.systemupdate.event;

import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.ccd.sdk.api.CCDConfig;
import uk.gov.hmcts.ccd.sdk.api.CaseDetails;
import uk.gov.hmcts.ccd.sdk.api.ConfigBuilder;
import uk.gov.hmcts.ccd.sdk.api.Permission;
import uk.gov.hmcts.ccd.sdk.api.callback.AboutToStartOrSubmitResponse;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentStatus;

@Component
public class RecordPaymentFailure implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String RECORD_PAYMENT_FAILURE = "record-payment-failure";

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(RECORD_PAYMENT_FAILURE)
            .forState(DivSearchState.AwaitingPayment)
            .name("Record payment failure")
            .grant(Permission.CRU, DivSearchRole.SYSTEM_UPDATE)
            .grantHistoryOnly(DivSearchRole.SUPERUSER)
            .explicitGrants()
            .aboutToSubmitCallback(this::recordFailure);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> recordFailure(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        var submittedPayment = details.getData().getPayment();
        var response = AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder();
        var reference = submittedPayment.getPaymentReference();
        var status = submittedPayment.getPaymentStatus();
        if (!StringUtils.hasText(reference) || status == null
            || PaymentStatus.isInProgressOrSuccessful(status)) {
            return response.errors(List.of("A payment reference and a confirmed unsuccessful outcome are required."))
                .build();
        }

        var saved = before.getData();
        var payment = saved.getPayment();
        var currentStatus = payment.getPaymentStatus();
        if (!reference.equals(payment.getPaymentReference())
            || (currentStatus != PaymentStatus.IN_PROGRESS && currentStatus != status)) {
            return response.errors(List.of("The payment failure must match the current payment attempt.")).build();
        }
        payment.recordCurrentPaymentStatus(status);
        return response.data(saved).build();
    }
}
