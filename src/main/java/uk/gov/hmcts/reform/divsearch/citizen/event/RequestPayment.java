package uk.gov.hmcts.reform.divsearch.citizen.event;

import java.util.List;
import org.springframework.stereotype.Component;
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
public class RequestPayment implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String REQUEST_PAYMENT = "request-payment";

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(REQUEST_PAYMENT)
            .forState(DivSearchState.AwaitingPayment)
            .name("Request payment")
            .grant(Permission.CR, DivSearchRole.CREATOR)
            .grantHistoryOnly(DivSearchRole.SUPERUSER)
            .aboutToSubmitCallback(this::request);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> request(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        var response = AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder();
        var saved = before.getData();
        var payment = saved.getPayment();
        var status = payment.getPaymentStatus();
        if (PaymentStatus.isInProgressOrSuccessful(status)) {
            return response.errors(List.of("Payment has already started for this request.")).build();
        }
        payment.setPaymentRequested(YesOrNo.YES);
        return response.data(saved).build();
    }
}
