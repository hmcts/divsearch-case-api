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
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentData;

@Component
public class CreateDraft implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String CREATE_DRAFT = "create-draft";

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(CREATE_DRAFT)
            .initialState(DivSearchState.Draft)
            .name("Create DA Search request")
            .aboutToSubmitCallback(this::initialiseDraft)
            .grant(Permission.CRU, DivSearchRole.SYSTEM_UPDATE)
            .grant(Permission.R, DivSearchRole.SUPERUSER);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> initialiseDraft(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        DivSearchCaseData data = details.getData();
        data.setCallbackMarker("callback-executed");
        data.setSourceCase(null);
        data.setCaseSearches(List.of());
        data.setCaseSearchRequest(null);
        data.setLatestCaseSearch(null);
        data.setConfirmedSearchId(null);
        data.setPayment(new PaymentData());
        data.setCopyDocument(null);
        data.setCopyLinkEmail(null);
        return AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder().data(data).build();
    }
}
