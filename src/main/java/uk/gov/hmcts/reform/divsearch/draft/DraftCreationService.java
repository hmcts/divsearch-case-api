package uk.gov.hmcts.reform.divsearch.draft;

import feign.FeignException;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGenerator;
import uk.gov.hmcts.reform.ccd.client.CaseAccessApi;
import uk.gov.hmcts.reform.ccd.client.model.CaseDataContent;
import uk.gov.hmcts.reform.ccd.client.model.Event;
import uk.gov.hmcts.reform.ccd.client.model.UserId;
import uk.gov.hmcts.reform.divsearch.ccd.CcdApi;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;
import uk.gov.hmcts.reform.divsearch.idam.IdamService;

import static uk.gov.hmcts.reform.divsearch.systemupdate.event.CreateDraft.CREATE_DRAFT;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration.JURISDICTION;
import static uk.gov.hmcts.reform.divsearch.draft.DraftSnapshot.isCaseReference;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.DRAFT_ACCESS_PENDING;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.DRAFT_CREATION_UNCONFIRMED;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.WORKFLOW_UNAVAILABLE;

@Service
@Slf4j
public class DraftCreationService {
    private final CcdApi ccdApi;
    private final CaseAccessApi caseAccessApi;
    private final IdamService idamService;
    private final AuthTokenGenerator authTokenGenerator;
    private final String caseType;

    DraftCreationService(
        CcdApi ccdApi,
        CaseAccessApi caseAccessApi,
        IdamService idamService,
        AuthTokenGenerator authTokenGenerator,
        @Value("${divsearch.case-type-suffix}") String suffix
    ) {
        this.ccdApi = ccdApi;
        this.caseAccessApi = caseAccessApi;
        this.idamService = idamService;
        this.authTokenGenerator = authTokenGenerator;
        this.caseType = DivSearchDefinition.caseTypeId(suffix);
    }

    public String createFor(String requesterId) {
        var credentials = systemUpdateCredentials();
        String caseReference = createDraft(credentials, requesterId);
        grantCreator(credentials, caseReference, requesterId);
        return caseReference;
    }

    private SystemUpdateCredentials systemUpdateCredentials() {
        try {
            var user = idamService.retrieveSystemUpdateUserDetails();
            return new SystemUpdateCredentials(user.id(), user.bearerToken(), serviceToken());
        } catch (IdamService.SystemUpdateAuthenticationException failure) {
            throw new DraftException(WORKFLOW_UNAVAILABLE, failure);
        }
    }

    private String serviceToken() {
        try {
            return authTokenGenerator.generate();
        } catch (FeignException exception) {
            log.warn("DA Search outbound S2S authentication failed with downstream status {}", exception.status());
            throw new DraftException(WORKFLOW_UNAVAILABLE, exception);
        }
    }

    private String createDraft(SystemUpdateCredentials credentials, String requesterId) {
        try {
            var event = ccdApi.startCase(credentials.userToken(), credentials.serviceToken(), caseType,
                CREATE_DRAFT);
            if (event == null || !StringUtils.hasText(event.getToken())) {
                log.warn("CCD returned no DA Search draft event token");
                throw new DraftException(DRAFT_CREATION_UNCONFIRMED);
            }
            var content = CaseDataContent.builder()
                .eventToken(event.getToken())
                .event(Event.builder().id(CREATE_DRAFT).build())
                .data(Map.of())
                .build();
            var submission = new CcdApi.OnBehalfOfCreation(content, requesterId);
            var created = ccdApi.createDraftOnBehalfOf(credentials.userToken(), credentials.serviceToken(), caseType,
                submission);
            if (created == null || !isCaseReference(created.id())) {
                log.warn("CCD returned no valid DA Search draft reference");
                throw new DraftException(DRAFT_CREATION_UNCONFIRMED);
            }
            return created.id();
        } catch (FeignException exception) {
            log.warn("DA Search draft creation failed with CCD status {}", exception.status());
            throw new DraftException(DRAFT_CREATION_UNCONFIRMED, exception);
        }
    }

    private void grantCreator(SystemUpdateCredentials credentials, String caseReference, String requesterId) {
        var requester = new UserId(requesterId);
        try {
            try {
                grantCreator(credentials, caseReference, requester);
            } catch (FeignException exception) {
                if (exception.status() >= 0 && exception.status() < 500) {
                    throw exception;
                }
                // CCD skips a CREATOR grant if it already exists. Retry access on the same draft.
                grantCreator(credentials, caseReference, requester);
            }
        } catch (FeignException exception) {
            log.warn("DA Search draft {} was created but the requester grant failed with CCD status {}",
                caseReference, exception.status());
            throw new DraftException(DRAFT_ACCESS_PENDING, exception);
        }
    }

    private void grantCreator(SystemUpdateCredentials credentials, String caseReference, UserId requester) {
        caseAccessApi.grantAccessToCase(credentials.userToken(), credentials.serviceToken(), credentials.id(),
            JURISDICTION,
            caseType,
            caseReference, requester);
    }

    private record SystemUpdateCredentials(String id, String userToken, String serviceToken) {
    }
}
