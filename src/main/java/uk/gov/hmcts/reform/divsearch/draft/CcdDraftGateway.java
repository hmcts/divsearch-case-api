package uk.gov.hmcts.reform.divsearch.draft;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGenerator;
import uk.gov.hmcts.reform.ccd.client.model.CaseDataContent;
import uk.gov.hmcts.reform.ccd.client.model.CaseDetails;
import uk.gov.hmcts.reform.ccd.client.model.Event;
import uk.gov.hmcts.reform.ccd.client.model.SearchResult;
import uk.gov.hmcts.reform.divsearch.ccd.CcdApi;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

import static uk.gov.hmcts.reform.divsearch.draft.DraftSnapshot.isCaseReference;

@Slf4j
@Component
class CcdDraftGateway {
    private final CcdApi ccd;
    private final AuthTokenGenerator authTokenGenerator;
    private final ObjectMapper mapper;
    private final String caseType;

    CcdDraftGateway(CcdApi ccd, AuthTokenGenerator authTokenGenerator, ObjectMapper mapper,
        @Value("${divsearch.case-type-suffix}") String suffix) {
        this.ccd = ccd;
        this.authTokenGenerator = authTokenGenerator;
        this.mapper = mapper;
        this.caseType = DivSearchDefinition.caseTypeId(suffix);
    }

    String serviceToken() {
        try {
            return authTokenGenerator.generate();
        } catch (FeignException failure) {
            log.warn("DA Search outbound S2S authentication failed with downstream status {}", failure.status());
            throw new Failure(Reason.SERVICE_AUTH_UNAVAILABLE, failure);
        }
    }

    CaseDetails readCase(String reference, String actor, String serviceToken) {
        if (!isCaseReference(reference)) {
            throw new Failure(Reason.NOT_FOUND);
        }
        try {
            var details = ccd.getCase(actor, serviceToken, reference);
            if (!isDivSearchCase(details)) {
                throw new Failure(Reason.NOT_FOUND);
            }
            return details;
        } catch (FeignException.Forbidden | FeignException.NotFound failure) {
            throw new Failure(Reason.NOT_FOUND, failure);
        } catch (FeignException failure) {
            throw new Failure(Reason.UNCONFIRMED, failure);
        }
    }

    DraftSnapshot readDraft(String reference, String actor, String serviceToken) {
        var details = readCase(reference, actor, serviceToken);
        return DraftSnapshot.from(details, reference, DivSearchState.valueOf(details.getState()), mapper);
    }

    SearchResult search(String actor, String serviceToken, String query) {
        try {
            return ccd.searchCases(actor, serviceToken, caseType, query);
        } catch (FeignException failure) {
            throw new Failure(Reason.UNCONFIRMED, failure);
        }
    }

    boolean isDivSearchCase(CaseDetails details) {
        return DraftSnapshot.isDivSearchCase(details, caseType);
    }

    Optional<Failure> trySubmitEvent(
        String reference, String eventId, Map<String, Object> data, String actor, String serviceToken
    ) {
        try {
            var event = ccd.startEvent(actor, serviceToken, reference, eventId);
            if (event == null || !StringUtils.hasText(event.getToken())) {
                throw new Failure(Reason.MISSING_EVENT_TOKEN);
            }
            ccd.submitDraftEvent(actor, serviceToken, reference,
                CaseDataContent.builder().eventToken(event.getToken()).event(Event.builder().id(eventId).build())
                    .data(data).build());
            return Optional.empty();
        } catch (FeignException failure) {
            log.warn("CCD DA Search event {} returned status {}", eventId, failure.status());
            return Optional.of(switch (failure.status()) {
                case 403, 404 -> new Failure(Reason.NOT_FOUND, failure);
                case 409 -> new Failure(Reason.CONFLICT, failure);
                case 422 -> new Failure(Reason.CONFLICT, failure, callbackErrors(failure.contentUTF8()));
                default -> new Failure(Reason.UNCONFIRMED, failure);
            });
        }
    }

    private List<String> callbackErrors(String body) {
        if (body == null) {
            return List.of();
        }
        try {
            var response = mapper.readTree(body);
            var errors = response == null ? null : response.path("callbackErrors");
            return errors != null && errors.isArray() ? errors.valueStream().map(JsonNode::asText).toList() : List.of();
        } catch (JsonProcessingException invalidResponse) {
            return List.of();
        }
    }

    enum Reason {
        NOT_FOUND,
        CONFLICT,
        UNCONFIRMED,
        MISSING_EVENT_TOKEN,
        SERVICE_AUTH_UNAVAILABLE
    }

    @Getter
    static class Failure extends RuntimeException {
        private final Reason reason;
        private final List<String> callbackErrors;

        Failure(Reason reason) {
            this(reason, null);
        }

        Failure(Reason reason, Throwable cause) {
            this(reason, cause, List.of());
        }

        Failure(Reason reason, Throwable cause, List<String> callbackErrors) {
            super(reason.name(), cause);
            this.reason = reason;
            this.callbackErrors = callbackErrors;
        }
    }
}
