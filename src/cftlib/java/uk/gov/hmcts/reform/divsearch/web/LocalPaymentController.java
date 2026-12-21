package uk.gov.hmcts.reform.divsearch.web;

import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;
import uk.gov.hmcts.reform.divsearch.draft.LocalPaymentSimulation;

import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static uk.gov.hmcts.reform.divsearch.web.IdamAuthenticationInterceptor.VERIFIED_USER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.web.IdamAuthenticationInterceptor.VERIFIED_USER_ID;
import static uk.gov.hmcts.reform.divsearch.web.IdamAuthenticationInterceptor.VERIFIED_USER_ROLES;

@RestController
@RequiresService(RequiresService.Caller.FRONTEND)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class LocalPaymentController {
    private final LocalPaymentSimulation simulation;

    @PostMapping("/drafts/{caseReference}/simulate-payment-success")
    ResponseEntity<CompletedDraft> complete(
        @PathVariable String caseReference,
        @RequestHeader(AUTHORIZATION) String requesterToken,
        @RequestAttribute(VERIFIED_USER_ID) String requesterId,
        @RequestAttribute(name = VERIFIED_USER_EMAIL, required = false) String requesterEmail,
        @RequestAttribute(VERIFIED_USER_ROLES) List<String> roles
    ) {
        if (!CitizenAccess.isEligible(roles)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        simulation.complete(caseReference, requesterToken, requesterId, requesterEmail);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new CompletedDraft(caseReference, DivSearchState.Completed));
    }

    record CompletedDraft(String caseReference, DivSearchState state) {
    }
}
