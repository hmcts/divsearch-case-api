package uk.gov.hmcts.reform.divsearch.systemupdate.event;

import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.ccd.sdk.api.CCDConfig;
import uk.gov.hmcts.ccd.sdk.api.CaseDetails;
import uk.gov.hmcts.ccd.sdk.api.ConfigBuilder;
import uk.gov.hmcts.ccd.sdk.api.Permission;
import uk.gov.hmcts.ccd.sdk.api.callback.AboutToStartOrSubmitResponse;
import uk.gov.hmcts.ccd.sdk.type.Document;
import uk.gov.hmcts.reform.divsearch.ccd.model.CopyLinkEmail;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentStatus;
import uk.gov.hmcts.reform.divsearch.ccd.model.SourceCase;

@Component
public class SendNotification implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String SEND_NOTIFICATION = "send-notification";

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(SEND_NOTIFICATION)
            .forStateTransition(DivSearchState.AwaitingPayment, DivSearchState.Completed)
            .name("Send copy notification")
            .grant(Permission.CRU, DivSearchRole.SYSTEM_UPDATE)
            .grantHistoryOnly(DivSearchRole.SUPERUSER)
            .explicitGrants()
            .aboutToSubmitCallback(this::recordAcceptedSend);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> recordAcceptedSend(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        var response = AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder();
        DivSearchCaseData saved = before.getData();
        var payment = saved.getPayment();
        String reference = payment.getPaymentReference();
        if (payment.getPaymentStatus() != PaymentStatus.SUCCESS || reference == null || reference.isBlank()) {
            return response.errors(List.of("Verify payment before sending the notification.")).build();
        }

        SourceCase sourceCase = saved.getSourceCase();
        if (sourceCase == null || !StringUtils.hasText(sourceCase.getReference()) || sourceCase.getSource() == null) {
            return response
                .errors(
                    List.of("A matched source case reference and source are required before sending the notification."))
                .build();
        }

        Document copy = details.getData().getCopyDocument();
        if (copy == null || !StringUtils.hasText(copy.getUrl()) || !StringUtils.hasText(copy.getBinaryUrl())
            || !StringUtils.hasText(copy.getFilename())) {
            return response.errors(List.of("A stored copy document is required before sending the notification."))
                .build();
        }

        CopyLinkEmail email = details.getData().getCopyLinkEmail();
        if (email == null || !StringUtils.hasText(email.getSentTo()) || email.getSentAt() == null) {
            return response.errors(List.of("A recorded copy-link send is required to complete the request.")).build();
        }

        saved.setCopyDocument(copy);
        saved.setCopyLinkEmail(email);
        return response.data(saved).build();
    }
}
