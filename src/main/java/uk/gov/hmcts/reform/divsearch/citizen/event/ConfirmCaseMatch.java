package uk.gov.hmcts.reform.divsearch.citizen.event;

import java.util.List;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.ccd.sdk.api.CCDConfig;
import uk.gov.hmcts.ccd.sdk.api.CaseDetails;
import uk.gov.hmcts.ccd.sdk.api.ConfigBuilder;
import uk.gov.hmcts.ccd.sdk.api.Permission;
import uk.gov.hmcts.ccd.sdk.api.callback.AboutToStartOrSubmitResponse;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearch;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchOutcome;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

@Component
public class ConfirmCaseMatch implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String CONFIRM_CASE_MATCH = "confirm-case-match";

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(CONFIRM_CASE_MATCH)
            .forStateTransition(DivSearchState.Draft, DivSearchState.AwaitingPayment)
            .name("Confirm case match")
            .grant(Permission.CR, DivSearchRole.CREATOR)
            .grantHistoryOnly(DivSearchRole.SUPERUSER)
            .explicitGrants()
            .aboutToSubmitCallback(this::confirm);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> confirm(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        var response = AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder();
        DivSearchCaseData saved = before == null ? null : before.getData();
        String confirmedSearchId = details.getData().getConfirmedSearchId();
        var latest = saved == null ? null : saved.latestSearch();
        if (!CaseSearch.isValidSearchId(confirmedSearchId) || latest == null
            || !confirmedSearchId.equals(latest.getSearchId()) || latest.getOutcome() != CaseSearchOutcome.MATCHED
            || !latest.hasValidOutcome()) {
            return response.errors(List.of("Confirm the latest successful case search before payment.")).build();
        }
        saved.setSourceCase(latest.getSourceCase());
        saved.setConfirmedSearchId(confirmedSearchId);
        return response.data(saved).build();
    }
}
