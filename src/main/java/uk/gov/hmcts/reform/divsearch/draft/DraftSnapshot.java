package uk.gov.hmcts.reform.divsearch.draft;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import uk.gov.hmcts.ccd.sdk.type.YesOrNo;
import uk.gov.hmcts.reform.ccd.client.model.CaseDetails;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearch;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchOutcome;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentStatus;
import uk.gov.hmcts.reform.divsearch.ccd.model.SourceCase;

import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration.JURISDICTION;

record DraftSnapshot(DraftStatus status, String confirmedSearchId) {
    static boolean isCaseReference(String reference) {
        return reference != null && reference.matches("[0-9]{16}");
    }

    static boolean isDivSearchCase(CaseDetails details, String caseType) {
        return details != null && caseType.equals(details.getCaseTypeId())
            && JURISDICTION.equals(details.getJurisdiction()) && details.getState() != null;
    }

    static DraftSnapshot from(CaseDetails details, String reference, DivSearchState state, ObjectMapper objectMapper) {
        var data = objectMapper.convertValue(details.getData() == null ? Map.of() : details.getData(),
            JourneyData.class);
        return new DraftSnapshot(data.status(reference, state), data.confirmedSearchId());
    }

    private static DraftStatus.SourceMatch toResponse(SourceCase sourceCase) {
        return sourceCase == null
            ? null
            : new DraftStatus.SourceMatch(sourceCase.getReference(), sourceCase.getSource());
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record JourneyData(
        SourceCase sourceCase,
        PaymentStatus paymentStatus,
        YesOrNo paymentRequested,
        CaseSearch latestCaseSearch,
        String confirmedSearchId
    ) {
        DraftStatus status(String caseReference, DivSearchState state) {
            boolean paymentUnlocked = !PaymentStatus.blocksNewPaymentOrCancellation(paymentStatus, paymentRequested);
            var boundSource = sourceCase != null && sourceCase.hasReferenceAndSource() ? toResponse(sourceCase) : null;
            var latest = latestCaseSearch;
            var searchResult = latest == null || latest.getSearchId() == null
                ? null
                : new DraftStatus.SearchResult(latest.getSearchId(), latest.getOutcome(),
                    latest.getOutcome() == CaseSearchOutcome.MATCHED ? toResponse(latest.getSourceCase()) : null);
            return new DraftStatus(caseReference, state, boundSource, paymentStatus,
                paymentUnlocked && (state == DivSearchState.Draft || state == DivSearchState.AwaitingPayment),
                paymentUnlocked && state == DivSearchState.AwaitingPayment, searchResult);
        }
    }
}
