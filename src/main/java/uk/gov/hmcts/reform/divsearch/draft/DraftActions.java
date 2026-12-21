package uk.gov.hmcts.reform.divsearch.draft;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchRequest;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

import static uk.gov.hmcts.reform.divsearch.citizen.event.CancelRequest.CANCEL_REQUEST;
import static uk.gov.hmcts.reform.divsearch.citizen.event.ConfirmCaseMatch.CONFIRM_CASE_MATCH;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RecordCaseSearch.RECORD_CASE_SEARCH;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RecordCaseSearch.SEARCH_ALREADY_RECORDED;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_CONFLICT;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_UPDATE_UNCONFIRMED;

@Service
@RequiredArgsConstructor
public class DraftActions {
    private final CcdDraftGateway ccd;

    public DraftStatus get(String caseReference, String requesterToken) {
        try {
            return ccd.readDraft(caseReference, requesterToken, ccd.serviceToken()).status();
        } catch (CcdDraftGateway.Failure failure) {
            throw DraftException.fromCcdFailure(failure);
        }
    }

    public DraftStatus recordSearch(String caseReference, String requesterToken, CaseSearchRequest search) {
        try {
            var serviceToken = ccd.serviceToken();
            if (ccd.readDraft(caseReference, requesterToken, serviceToken).status().state() != DivSearchState.Draft) {
                throw new DraftException(REQUEST_CONFLICT);
            }
            var failure = ccd.trySubmitEvent(caseReference, RECORD_CASE_SEARCH, Map.of("caseSearchRequest", search),
                requesterToken, serviceToken);
            if (failure.isPresent()
                && !failure.get().getCallbackErrors().equals(List.of(SEARCH_ALREADY_RECORDED))) {
                throw DraftException.fromCcdFailure(failure.get());
            }
            return ccd.readDraft(caseReference, requesterToken, serviceToken).status();
        } catch (CcdDraftGateway.Failure failure) {
            throw DraftException.fromCcdFailure(failure);
        }
    }

    public DraftStatus confirmMatch(String caseReference, String requesterToken, String searchId) {
        return transition(caseReference, requesterToken, CONFIRM_CASE_MATCH,
            Map.of("confirmedSearchId", searchId),
            request -> request.status().state() == DivSearchState.Draft,
            request -> request.status().state() == DivSearchState.AwaitingPayment
                && searchId.equals(request.confirmedSearchId()));
    }

    public DraftStatus cancel(String caseReference, String requesterToken) {
        return transition(caseReference, requesterToken, CANCEL_REQUEST, Map.of(),
            request -> request.status().state() == DivSearchState.Draft
                || request.status().state() == DivSearchState.AwaitingPayment,
            request -> request.status().state() == DivSearchState.Cancelled);
    }

    private DraftStatus transition(
        String caseReference, String requesterToken, String eventId, Map<String, Object> data,
        Predicate<DraftSnapshot> allowed, Predicate<DraftSnapshot> applied
    ) {
        try {
            var serviceToken = ccd.serviceToken();
            var current = ccd.readDraft(caseReference, requesterToken, serviceToken);
            if (applied.test(current)) {
                return current.status();
            }
            if (!allowed.test(current)) {
                throw new DraftException(REQUEST_CONFLICT);
            }

            var failure = ccd.trySubmitEvent(caseReference, eventId, data, requesterToken, serviceToken);
            // A timed-out or conflicting submission may already have been applied by CCD.
            var saved = ccd.readDraft(caseReference, requesterToken, serviceToken);
            if (applied.test(saved)) {
                return saved.status();
            }
            if (!allowed.test(saved)) {
                throw new DraftException(REQUEST_CONFLICT, failure.orElse(null));
            }
            throw failure.map(DraftException::fromCcdFailure)
                .orElseGet(() -> new DraftException(REQUEST_UPDATE_UNCONFIRMED));
        } catch (CcdDraftGateway.Failure failure) {
            throw DraftException.fromCcdFailure(failure);
        }
    }

}
