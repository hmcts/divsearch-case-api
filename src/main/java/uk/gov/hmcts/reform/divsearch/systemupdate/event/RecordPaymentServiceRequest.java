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

@Component
public class RecordPaymentServiceRequest implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String RECORD_PAYMENT_SERVICE_REQUEST = "record-payment-service-request";

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(RECORD_PAYMENT_SERVICE_REQUEST)
            .forState(DivSearchState.AwaitingPayment)
            .name("Record payment service request")
            .grant(Permission.CRU, DivSearchRole.SYSTEM_UPDATE)
            .grantHistoryOnly(DivSearchRole.SUPERUSER)
            .explicitGrants()
            .aboutToSubmitCallback(this::recordServiceRequest);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> recordServiceRequest(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        var response = AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder();
        var reference = details.getData().getPayment().getPaymentServiceRequestReference();
        if (!StringUtils.hasText(reference)) {
            return response.errors(List.of("A payment service request reference is required.")).build();
        }

        var saved = before.getData();
        var payment = saved.getPayment();
        var currentReference = payment.getPaymentServiceRequestReference();
        if (StringUtils.hasText(currentReference) && !currentReference.equals(reference)) {
            return response.errors(List.of("The recorded payment service request cannot be replaced.")).build();
        }

        payment.setPaymentServiceRequestReference(reference);
        return response.data(saved).build();
    }
}
