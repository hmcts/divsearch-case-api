package uk.gov.hmcts.reform.divsearch.citizen.event;

import com.google.common.hash.Hashing;
import java.nio.charset.StandardCharsets;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.ccd.sdk.api.CCDConfig;
import uk.gov.hmcts.ccd.sdk.api.CaseDetails;
import uk.gov.hmcts.ccd.sdk.api.ConfigBuilder;
import uk.gov.hmcts.ccd.sdk.api.Permission;
import uk.gov.hmcts.ccd.sdk.api.callback.AboutToStartOrSubmitResponse;
import uk.gov.hmcts.reform.divsearch.lookup.SourceCaseLookup;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearch;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchOutcome;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

@Component
@RequiredArgsConstructor
public class RecordCaseSearch implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String RECORD_CASE_SEARCH = "record-case-search";
    public static final String SEARCH_ALREADY_RECORDED = "CASE_SEARCH_ALREADY_RECORDED";

    private final SourceCaseLookup lookup;

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.event(RECORD_CASE_SEARCH)
            .forState(DivSearchState.Draft)
            .name("Record case search")
            .grant(Permission.CR, DivSearchRole.CREATOR)
            .grantHistoryOnly(DivSearchRole.SUPERUSER)
            .explicitGrants()
            .aboutToSubmitCallback(this::record);
    }

    private AboutToStartOrSubmitResponse<DivSearchCaseData, DivSearchState> record(
        CaseDetails<DivSearchCaseData, DivSearchState> details,
        CaseDetails<DivSearchCaseData, DivSearchState> before
    ) {
        var response = AboutToStartOrSubmitResponse.<DivSearchCaseData, DivSearchState>builder();
        var request = details.getData().getCaseSearchRequest();
        if (before == null || request == null || !request.hasValidInput()) {
            return response.errors(List.of("Supply a valid search ID and case reference.")).build();
        }

        var saved = before.getData();
        String searchId = request.getSearchId();
        String reference = request.normalisedReference();
        String digest = Hashing.sha256().hashString(searchId + ":" + reference, StandardCharsets.UTF_8).toString();
        var previousSearch = saved.findSearch(searchId);
        if (previousSearch.isPresent()) {
            String message = digest.equals(previousSearch.get().getReferenceDigest())
                ? SEARCH_ALREADY_RECORDED
                : "This search ID has already been used.";
            return response.errors(List.of(message)).build();
        }
        var observation = lookUp(searchId, reference);
        observation.setReferenceDigest(digest);
        saved.recordSearch(observation);
        saved.setCaseSearchRequest(null);
        return response.data(saved).build();
    }

    private CaseSearch lookUp(String searchId, String reference) {
        try {
            var match = lookup.find(reference).orElse(null);
            return new CaseSearch(searchId, match == null ? CaseSearchOutcome.NO_MATCH : CaseSearchOutcome.MATCHED,
                match);
        } catch (SourceCaseLookup.UnavailableException unavailable) {
            return new CaseSearch(searchId, CaseSearchOutcome.ERROR, null);
        }
    }
}
