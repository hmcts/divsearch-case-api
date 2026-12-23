package uk.gov.hmcts.reform.divsearch.draft;

import feign.FeignException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.reform.ccd.client.CaseAssignmentApi;

import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition.CREATOR_ACCESS_PROFILE;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_NOT_FOUND;

@Component
@RequiredArgsConstructor
class DraftOwnership {
    private final CaseAssignmentApi assignmentApi;

    void requireCreator(String reference, String requesterToken, String requesterId, String serviceToken) {
        if (!creatorReferences(List.of(reference), requesterToken, requesterId, serviceToken).contains(reference)) {
            throw new DraftException(REQUEST_NOT_FOUND);
        }
    }

    Set<String> creatorReferences(List<String> references, String requesterToken, String requesterId,
        String serviceToken) {
        try {
            var response = assignmentApi.getUserRoles(requesterToken, serviceToken, references, List.of(requesterId));
            if (response == null || response.getCaseAssignmentUserRoles() == null) {
                throw new CcdDraftGateway.Failure(CcdDraftGateway.Reason.UNCONFIRMED);
            }
            return response.getCaseAssignmentUserRoles().stream()
                .filter(
                    role -> requesterId.equals(role.getUserId()) && CREATOR_ACCESS_PROFILE.equals(role.getCaseRole()))
                .map(role -> role.getCaseDataId())
                .collect(Collectors.toUnmodifiableSet());
        } catch (FeignException failure) {
            throw new CcdDraftGateway.Failure(CcdDraftGateway.Reason.UNCONFIRMED, failure);
        }
    }
}
