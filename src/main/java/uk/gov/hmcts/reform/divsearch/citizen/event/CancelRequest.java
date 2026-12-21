package uk.gov.hmcts.reform.divsearch.citizen.event;

import java.util.EnumSet;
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
public class CancelRequest implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String CANCEL_REQUEST = "cancel-request";

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(CANCEL_REQUEST)
            .forStateTransition(EnumSet.of(DivSearchState.Draft, DivSearchState.AwaitingPayment),
                DivSearchState.Cancelled)
            .name("Cancel request")
            .grant(Permission.CR, DivSearchRole.CREATOR)
            .grantHistoryOnly(DivSearchRole.SUPERUSER)
            .explicitGrants()
            .aboutToSubmitCallback(this::cancel);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> cancel(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        var response = AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder();
        var saved = before.getData();
        var payment = saved.getPayment();
        if (PaymentStatus.blocksNewPaymentOrCancellation(payment.getPaymentStatus(), payment.getPaymentRequested())) {
            return response.errors(List.of("This request has an unresolved or successful payment.")).build();
        }
        return response.data(saved).build();
    }
}
