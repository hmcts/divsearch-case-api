package uk.gov.hmcts.reform.divsearch.draft;

import feign.FeignException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGenerator;
import uk.gov.hmcts.reform.ccd.client.CaseAccessApi;
import uk.gov.hmcts.reform.ccd.client.model.CaseDataContent;
import uk.gov.hmcts.reform.ccd.client.model.Event;
import uk.gov.hmcts.reform.ccd.client.model.StartEventResponse;
import uk.gov.hmcts.reform.ccd.client.model.UserId;
import uk.gov.hmcts.reform.divsearch.ccd.CcdApi;
import uk.gov.hmcts.reform.divsearch.idam.IdamService;
import uk.gov.hmcts.reform.idam.client.IdamClient;
import uk.gov.hmcts.reform.idam.client.OAuth2Configuration;
import uk.gov.hmcts.reform.idam.client.models.TokenResponse;
import uk.gov.hmcts.reform.idam.client.models.UserInfo;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.refEq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DraftCreationServiceTest {
    private static final String CASE_TYPE = "DIV_SEARCH-47";
    private static final String EVENT = "create-draft";
    private static final String CASE_REFERENCE = "1234567890123456";
    private static final String REQUESTER = "verified-requester-id";
    private static final String SYSTEM_UPDATE_USER_ID = "system-update-user-id";
    private static final String USER_TOKEN = "Bearer system-update-token";
    private static final String SERVICE_TOKEN = "Bearer case-api-service-token";
    private static final CcdApi.OnBehalfOfCreation SUBMISSION = new CcdApi.OnBehalfOfCreation(
        CaseDataContent.builder().eventToken("event-token").event(Event.builder().id(EVENT).build()).data(Map.of())
            .build(),
        REQUESTER);
    private static final UserId CASE_USER = new UserId(REQUESTER);

    private final CcdApi ccdApi = mock(CcdApi.class);
    private final CaseAccessApi caseAccessApi = mock(CaseAccessApi.class);
    private final IdamClient idam = mock(IdamClient.class);
    private final AuthTokenGenerator authTokenGenerator = mock(AuthTokenGenerator.class);
    private final IdamService idamService = new IdamService(idam,
        new OAuth2Configuration("", "test-client", "test-client-secret", "openid profile roles"),
        "system-update@example.com", "test-password");
    private final DraftCreationService service = new DraftCreationService(ccdApi, caseAccessApi, idamService,
        authTokenGenerator, "47");

    @BeforeEach
    void prepareDraft() {
        when(idam.getAccessTokenResponse("system-update@example.com", "test-password")).thenReturn(
            new TokenResponse("system-update-token", "600", "", "", "", "Bearer"));
        when(idam.getUserInfo(USER_TOKEN)).thenReturn(UserInfo.builder()
            .uid(SYSTEM_UPDATE_USER_ID)
            .roles(List.of("caseworker-divorce-systemupdate", "caseworker-divorce"))
            .build());
        when(authTokenGenerator.generate()).thenReturn(SERVICE_TOKEN);
        when(ccdApi.startCase(USER_TOKEN, SERVICE_TOKEN, CASE_TYPE, EVENT))
            .thenReturn(StartEventResponse.builder().token("event-token").build());
        when(ccdApi.createDraftOnBehalfOf(USER_TOKEN, SERVICE_TOKEN, CASE_TYPE, SUBMISSION))
            .thenReturn(new CcdApi.CreatedCase(CASE_REFERENCE));
    }

    @Test
    void retriesOnlyTheGrantAfterATransientFailure() {
        var failure = mock(FeignException.class);
        when(failure.status()).thenReturn(503);
        doThrow(failure).doNothing().when(caseAccessApi)
            .grantAccessToCase(eq(USER_TOKEN), eq(SERVICE_TOKEN), eq(SYSTEM_UPDATE_USER_ID), eq("DIVORCE"),
                eq(CASE_TYPE),
                eq(CASE_REFERENCE), refEq(CASE_USER));

        assertThat(service.createFor(REQUESTER)).isEqualTo(CASE_REFERENCE);

        assertCcdCalls(2);
    }

    @Test
    void reportsPendingAccessWhenCcdRejectsTheGrantForASystemUpdateUserWithoutTheGrantRole() {
        when(idam.getUserInfo(USER_TOKEN)).thenReturn(UserInfo.builder().uid(SYSTEM_UPDATE_USER_ID)
            .roles(List.of("caseworker-divorce-systemupdate")).build());
        var failure = mock(FeignException.class);
        when(failure.status()).thenReturn(403);
        doThrow(failure).when(caseAccessApi)
            .grantAccessToCase(eq(USER_TOKEN), eq(SERVICE_TOKEN), eq(SYSTEM_UPDATE_USER_ID), eq("DIVORCE"),
                eq(CASE_TYPE),
                eq(CASE_REFERENCE), refEq(CASE_USER));

        assertThatExceptionOfType(DraftException.class).isThrownBy(() -> service.createFor(REQUESTER))
            .satisfies(exception -> {
                assertThat(exception.getCode()).isEqualTo(DraftException.Code.DRAFT_ACCESS_PENDING);
                assertThat(exception.getCause()).isSameAs(failure);
            });

        assertCcdCalls(1);
    }

    @Test
    void reportsCreationUnconfirmedWhenCcdRejectsASystemUpdateUserWithoutCreateAccess() {
        when(idam.getUserInfo(USER_TOKEN)).thenReturn(UserInfo.builder().uid(SYSTEM_UPDATE_USER_ID)
            .roles(List.of("caseworker-divorce")).build());
        var failure = mock(FeignException.Forbidden.class);
        when(ccdApi.startCase(USER_TOKEN, SERVICE_TOKEN, CASE_TYPE, EVENT)).thenThrow(failure);

        assertThatExceptionOfType(DraftException.class).isThrownBy(() -> service.createFor(REQUESTER))
            .withCause(failure)
            .satisfies(
                exception -> assertThat(exception.getCode()).isEqualTo(DraftException.Code.DRAFT_CREATION_UNCONFIRMED));

        verify(ccdApi).startCase(USER_TOKEN, SERVICE_TOKEN, CASE_TYPE, EVENT);
        verifyNoMoreInteractions(ccdApi);
        verifyNoInteractions(caseAccessApi);
    }

    @Test
    void requiresASystemUpdateUidBeforeStartingCcd() {
        when(idam.getUserInfo(USER_TOKEN)).thenReturn(UserInfo.builder()
            .roles(List.of("caseworker-divorce-systemupdate", "caseworker-divorce")).build());

        assertThatExceptionOfType(DraftException.class).isThrownBy(() -> service.createFor(REQUESTER))
            .satisfies(
                exception -> assertThat(exception.getCode()).isEqualTo(DraftException.Code.WORKFLOW_UNAVAILABLE));

        verifyNoInteractions(authTokenGenerator, ccdApi, caseAccessApi);
    }

    @Test
    void reportsWorkflowUnavailableWhenOutboundS2sAuthenticationFails() {
        var failure = mock(FeignException.ServiceUnavailable.class);
        when(failure.status()).thenReturn(503);
        when(authTokenGenerator.generate()).thenThrow(failure);

        assertThatExceptionOfType(DraftException.class).isThrownBy(() -> service.createFor(REQUESTER))
            .withCause(failure)
            .satisfies(
                exception -> assertThat(exception.getCode()).isEqualTo(DraftException.Code.WORKFLOW_UNAVAILABLE));

        verifyNoInteractions(ccdApi, caseAccessApi);
    }

    private void assertCcdCalls(int grantCalls) {
        var calls = inOrder(ccdApi, caseAccessApi);
        calls.verify(ccdApi).startCase(USER_TOKEN, SERVICE_TOKEN, CASE_TYPE, EVENT);
        calls.verify(ccdApi).createDraftOnBehalfOf(USER_TOKEN, SERVICE_TOKEN, CASE_TYPE, SUBMISSION);
        calls.verify(caseAccessApi, times(grantCalls))
            .grantAccessToCase(eq(USER_TOKEN), eq(SERVICE_TOKEN), eq(SYSTEM_UPDATE_USER_ID), eq("DIVORCE"),
                eq(CASE_TYPE),
                eq(CASE_REFERENCE), refEq(CASE_USER));
        verifyNoMoreInteractions(ccdApi, caseAccessApi);
    }
}
