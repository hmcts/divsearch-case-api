package uk.gov.hmcts.reform.divsearch.web;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;
import uk.gov.hmcts.reform.divsearch.draft.LocalPaymentSimulation;

import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static uk.gov.hmcts.reform.divsearch.web.IdamAuthenticationInterceptor.VERIFIED_USER_EMAIL;
import static uk.gov.hmcts.reform.divsearch.web.IdamAuthenticationInterceptor.VERIFIED_USER_ID;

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
        @RequestAttribute(name = VERIFIED_USER_EMAIL, required = false) String requesterEmail
    ) {
        simulation.complete(caseReference, requesterToken, requesterId, requesterEmail);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new CompletedDraft(caseReference, DivSearchState.Completed));
    }

    record CompletedDraft(String caseReference, DivSearchState state) {
    }
}
