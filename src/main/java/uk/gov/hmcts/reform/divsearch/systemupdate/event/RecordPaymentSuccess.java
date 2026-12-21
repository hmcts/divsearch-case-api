package uk.gov.hmcts.reform.divsearch.systemupdate.event;

import java.util.List;
import org.springframework.stereotype.Component;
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
public class RecordPaymentSuccess implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String RECORD_PAYMENT_SUCCESS = "record-payment-success";

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(RECORD_PAYMENT_SUCCESS)
            .forState(DivSearchState.AwaitingPayment)
            .name("Record verified payment")
            .grant(Permission.CRU, DivSearchRole.SYSTEM_UPDATE)
            .grantHistoryOnly(DivSearchRole.SUPERUSER)
            .explicitGrants()
            .aboutToSubmitCallback(this::recordPayment);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> recordPayment(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        var response = AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder();
        String reference = details.getData().getPayment().getPaymentReference();
        if (reference == null || reference.isBlank()) {
            return response.errors(List.of("A verified payment reference is required.")).build();
        }

        DivSearchCaseData saved = before.getData();
        var payment = saved.getPayment();
        PaymentStatus status = payment.getPaymentStatus();
        if (!reference.equals(payment.getPaymentReference())
            || (status != PaymentStatus.IN_PROGRESS && status != PaymentStatus.SUCCESS)) {
            return response.errors(List.of("The verified payment must match the current payment attempt.")).build();
        }

        payment.recordCurrentPaymentStatus(PaymentStatus.SUCCESS);
        return response.data(saved).build();
    }
}
