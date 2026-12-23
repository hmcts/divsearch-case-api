package uk.gov.hmcts.reform.divsearch.web;

import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.reform.divsearch.draft.ActiveDraftDiscovery;
import uk.gov.hmcts.reform.divsearch.draft.DraftActions;
import uk.gov.hmcts.reform.divsearch.draft.DraftCreationService;
import uk.gov.hmcts.reform.divsearch.draft.DraftStatus;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearch;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchRequest;

import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static uk.gov.hmcts.reform.divsearch.web.IdamAuthenticationInterceptor.VERIFIED_USER_ID;
import static uk.gov.hmcts.reform.divsearch.web.IdamAuthenticationInterceptor.VERIFIED_USER_ROLES;

@RestController
@RequiresService(RequiresService.Caller.FRONTEND)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class DraftController {
    private final DraftCreationService draftCreationService;
    private final ActiveDraftDiscovery activeDraftDiscovery;
    private final DraftActions draftActions;

    @PostMapping("/drafts")
    @ResponseStatus(HttpStatus.CREATED)
    DraftReference create(@RequestAttribute(VERIFIED_USER_ID) String requesterId) {
        return new DraftReference(draftCreationService.createFor(requesterId));
    }

    @GetMapping("/drafts/active")
    ResponseEntity<DraftStatus> findActive(
        @RequestHeader(AUTHORIZATION) String requesterToken,
        @RequestAttribute(VERIFIED_USER_ROLES) List<String> roles,
        @RequestParam(name = "excludeCancelledReference", required = false) String excludeCancelledReference
    ) {
        if (CitizenAccess.hasPrivilegedRole(roles)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        }
        var result = excludeCancelledReference == null
            ? activeDraftDiscovery.findActive(requesterToken)
            : activeDraftDiscovery.findActive(requesterToken, excludeCancelledReference);
        return result
            .map(draft -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(draft))
            .orElseGet(() -> ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build());
    }

    @GetMapping("/drafts/{caseReference}")
    ResponseEntity<DraftStatus> get(
        @PathVariable String caseReference,
        @RequestHeader(AUTHORIZATION) String requesterToken
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(draftActions.get(caseReference, requesterToken));
    }

    @PostMapping("/drafts/{caseReference}/case-searches")
    DraftStatus recordSearch(
        @PathVariable String caseReference,
        @RequestHeader(AUTHORIZATION) String requesterToken, @RequestBody CaseSearchRequest request
    ) {
        if (!request.hasValidInput()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "A valid search ID and case reference are required");
        }
        return draftActions.recordSearch(caseReference, requesterToken, request);
    }

    @PostMapping("/drafts/{caseReference}/confirm-case-match")
    DraftStatus confirmMatch(
        @PathVariable String caseReference,
        @RequestHeader(AUTHORIZATION) String requesterToken, @RequestBody MatchConfirmation request
    ) {
        if (!CaseSearch.isValidSearchId(request.searchId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid search ID is required");
        }
        return draftActions.confirmMatch(caseReference, requesterToken, request.searchId());
    }

    @PostMapping("/drafts/{caseReference}/cancel")
    DraftStatus cancel(
        @PathVariable String caseReference,
        @RequestHeader(AUTHORIZATION) String requesterToken
    ) {
        return draftActions.cancel(caseReference, requesterToken);
    }

    record MatchConfirmation(String searchId) {
    }

    record DraftReference(String caseReference) {
    }
}
