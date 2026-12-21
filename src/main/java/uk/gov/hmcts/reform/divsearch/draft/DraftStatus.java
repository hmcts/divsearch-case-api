package uk.gov.hmcts.reform.divsearch.draft;

import io.swagger.v3.oas.annotations.media.Schema;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchOutcome;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentStatus;
import uk.gov.hmcts.reform.divsearch.ccd.model.Source;

public record DraftStatus(
    String caseReference,
    DivSearchState state,
    SourceMatch sourceCase,
    PaymentStatus paymentStatus,
    boolean canCancel,
    boolean canStartPayment,
    SearchResult latestSearch
) {
    @Schema(name = "SourceCase")
    public record SourceMatch(String reference, Source source) {
    }

    public record SearchResult(String searchId, CaseSearchOutcome outcome, SourceMatch sourceCase) {
    }
}
