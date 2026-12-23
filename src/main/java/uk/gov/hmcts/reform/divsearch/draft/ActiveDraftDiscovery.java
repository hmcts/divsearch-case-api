package uk.gov.hmcts.reform.divsearch.draft;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import uk.gov.hmcts.reform.ccd.client.model.CaseDetails;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

import static uk.gov.hmcts.reform.divsearch.draft.DraftSnapshot.isCaseReference;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.ACTIVE_DRAFT_LOOKUP_UNAVAILABLE;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_CONFLICT;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_NOT_FOUND;

@Service
@RequiredArgsConstructor
public class ActiveDraftDiscovery {
    private static final int PAGE_SIZE = 25;
    private static final int MAX_RESULTS = 10_000;
    private static final String ACTIVE_DRAFT_SEARCH = """
        {
          "native_es_query": {
            "size": %d,
            "from": %d,
            "track_total_hits": true,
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
    private final DraftOwnership ownership;
    private final ObjectMapper objectMapper;

    public Optional<DraftStatus> findActive(String requesterToken, String requesterId,
        String excludeCancelledReference) {
        if (excludeCancelledReference != null && !isCaseReference(excludeCancelledReference)) {
            throw new DraftException(REQUEST_NOT_FOUND);
        }
        try {
            String serviceToken = ccd.serviceToken();
            if (excludeCancelledReference != null) {
                ownership.requireCreator(excludeCancelledReference, requesterToken, requesterId, serviceToken);
                if (ccd.readDraft(excludeCancelledReference, requesterToken, serviceToken).status()
                    .state() != DivSearchState.Cancelled) {
                    throw new DraftException(REQUEST_CONFLICT);
                }
            }
            return search(requesterToken, requesterId, serviceToken, excludeCancelledReference);
        } catch (CcdDraftGateway.Failure failure) {
            if (failure.getReason() == CcdDraftGateway.Reason.NOT_FOUND) {
                throw DraftException.fromCcdFailure(failure);
            }
            throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE, failure);
        } catch (IllegalArgumentException failure) {
            throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE, failure);
        }
    }

    private Optional<DraftStatus> search(String requesterToken, String requesterId, String serviceToken,
        String excludeCancelledReference) {
        Integer total = null;
        for (int offset = 0; offset < MAX_RESULTS; offset += PAGE_SIZE) {
            var result = ccd.search(requesterToken, serviceToken, activeDraftSearch(excludeCancelledReference, offset));
            if (result == null || result.getCases() == null || result.getTotal() < 0
                || (total != null && result.getTotal() != total)) {
                throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
            }
            total = result.getTotal();

            var hits = new LinkedHashMap<String, CaseDetails>();
            for (var hit : result.getCases()) {
                if (!ccd.isDivSearchCase(hit) || hit.getId() == null || !isCaseReference(hit.getId().toString())) {
                    throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
                }
                hits.put(hit.getId().toString(), hit);
            }
            if (!hits.isEmpty()) {
                var owned = ownership.creatorReferences(List.copyOf(hits.keySet()), requesterToken, requesterId,
                    serviceToken);
                var firstOwned = hits.entrySet().stream().filter(hit -> owned.contains(hit.getKey())).findFirst();
                if (firstOwned.isPresent()) {
                    return Optional.of(toStatus(firstOwned.orElseThrow().getValue()));
                }
            }

            if (total <= offset + result.getCases().size()) {
                return Optional.empty();
            }
            if (result.getCases().size() < PAGE_SIZE) {
                throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
            }
        }
        throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
    }

    private DraftStatus toStatus(CaseDetails hit) {
        var state = DivSearchState.valueOf(hit.getState());
        if (state != DivSearchState.Draft && state != DivSearchState.AwaitingPayment) {
            throw new DraftException(ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
        }
        return DraftSnapshot.from(hit, hit.getId().toString(), state, objectMapper).status();
    }

    private String activeDraftSearch(String excludeCancelledReference, int offset) {
        var activeStates = Map.of("terms", Map.of("state.keyword", List.of("draft", "awaitingpayment")));
        var query = excludeCancelledReference == null
            ? activeStates
            : Map.of("bool", Map.of("filter", activeStates,
                "must_not", Map.of("term", Map.of("reference.keyword", excludeCancelledReference))));
        return ACTIVE_DRAFT_SEARCH.formatted(PAGE_SIZE, offset, objectMapper.valueToTree(query).toString());
    }
}
