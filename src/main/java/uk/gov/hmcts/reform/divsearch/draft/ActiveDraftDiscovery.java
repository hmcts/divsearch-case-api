package uk.gov.hmcts.reform.divsearch.draft;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import uk.gov.hmcts.reform.ccd.client.model.SearchResult;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

import static uk.gov.hmcts.reform.divsearch.draft.DraftSnapshot.isCaseReference;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.ACTIVE_DRAFT_LOOKUP_UNAVAILABLE;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_CONFLICT;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_NOT_FOUND;

@Service
@RequiredArgsConstructor
public class ActiveDraftDiscovery {
    private static final String ACTIVE_DRAFT_SEARCH = """
        {
          "native_es_query": {
            "size": 1,
            "_source": [
              "data.sourceCase.reference", "data.sourceCase.source",
              "data.paymentStatus", "data.paymentRequested",
              "data.latestCaseSearch.searchId", "data.latestCaseSearch.outcome",
              "data.latestCaseSearch.sourceCase.reference", "data.latestCaseSearch.sourceCase.source"
            ],
            "query": %s,
            "sort": [{ "last_modified": "desc" }, { "reference.keyword": "desc" }]
          },
          "supplementary_data": []
        }
        """;

    private final CcdDraftGateway ccd;
    private final ObjectMapper objectMapper;

    public Optional<DraftStatus> findActive(String requesterToken) {
        return findActive(requesterToken, null);
    }

    public Optional<DraftStatus> findActive(String requesterToken, String excludeCancelledReference) {
        if (excludeCancelledReference != null && !isCaseReference(excludeCancelledReference)) {
            throw new DraftException(REQUEST_NOT_FOUND);
        }
        SearchResult result;
        try {
            String serviceToken = ccd.serviceToken();
            if (excludeCancelledReference != null
                && ccd.readDraft(excludeCancelledReference, requesterToken, serviceToken).status()
                    .state() != DivSearchState.Cancelled) {
                throw new DraftException(REQUEST_CONFLICT);
            }
            result = ccd.search(requesterToken, serviceToken, activeDraftSearch(excludeCancelledReference));
        } catch (CcdDraftGateway.Failure failure) {
            if (failure.getReason() == CcdDraftGateway.Reason.NOT_FOUND) {
                throw DraftException.fromCcdFailure(failure);
            }
            throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE, failure);
        } catch (IllegalArgumentException failure) {
            throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE, failure);
        }
        if (result == null || result.getCases() == null) {
            throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
        }
        if (result.getCases().isEmpty()) {
            if (result.getTotal() != 0) {
                throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
            }
            return Optional.empty();
        }

        var hit = result.getCases().getFirst();
        if (!ccd.isDivSearchCase(hit) || hit.getId() == null
            || !isCaseReference(hit.getId().toString())) {
            throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
        }
        try {
            var state = DivSearchState.valueOf(hit.getState());
            if (state != DivSearchState.Draft && state != DivSearchState.AwaitingPayment) {
                throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
            }
            return Optional.of(DraftSnapshot.from(hit, hit.getId().toString(), state, objectMapper).status());
        } catch (IllegalArgumentException failure) {
            throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE, failure);
        }
    }

    private String activeDraftSearch(String excludeCancelledReference) {
        var activeStates = Map.of("terms", Map.of("state.keyword", List.of("draft", "awaitingpayment")));
        var query = excludeCancelledReference == null
            ? activeStates
            : Map.of("bool", Map.of("filter", activeStates,
                "must_not", Map.of("term", Map.of("reference.keyword", excludeCancelledReference))));
        return ACTIVE_DRAFT_SEARCH.formatted(objectMapper.valueToTree(query).toString());
    }
}
