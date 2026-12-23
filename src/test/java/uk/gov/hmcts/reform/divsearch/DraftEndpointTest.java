package uk.gov.hmcts.reform.divsearch;

import java.net.http.HttpRequest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchOutcome;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchRequest;
import uk.gov.hmcts.reform.divsearch.ccd.model.Source;
import uk.gov.hmcts.reform.divsearch.draft.DraftException;
import uk.gov.hmcts.reform.divsearch.draft.DraftStatus;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;
import uk.gov.hmcts.reform.idam.client.models.UserInfo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DraftEndpointTest extends DivSearchHttpTest {
    private static final String CASE_REFERENCE = "1234567890123456";
    private static final String REQUEST_PATH = "/drafts/" + CASE_REFERENCE;
    private static final String SEARCH_ID = "20000000-0000-4000-8000-000000000000";

    @Test
    void requiresAUserTokenOnTheDraftEndpoint() throws Exception {
        assertThat(send(request("/drafts").POST(HttpRequest.BodyPublishers.noBody())).statusCode()).isEqualTo(401);
        verifyNoInteractions(idamApi, serviceAuth);
    }

    @Test
    void validUserTokenAloneCannotCreateADraft() throws Exception {
        allowUserToken();
        assertThat(send(draftRequest().header("Authorization", USER_TOKEN)).statusCode()).isEqualTo(401);
        verifyNoInteractions(draftCreationService, serviceAuth);
    }

    @Test
    void validServiceTokenAloneCannotCreateADraft() throws Exception {
        allowFrontendToken();
        assertThat(send(draftRequest().header("ServiceAuthorization", FRONTEND_TOKEN)).statusCode()).isEqualTo(401);
        verifyNoInteractions(draftCreationService, activeDraftDiscovery, draftActions);
    }

    @Test
    void allowsAnApprovedFrontendToCreateADraftForTheVerifiedRequester() throws Exception {
        allowUserToken();
        allowFrontendToken();
        when(draftCreationService.createFor("synthetic-caseworker")).thenReturn("1234567890123456");

        var response = send(draftRequest().header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", FRONTEND_TOKEN));

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(json.readTree(response.body()).path("caseReference").asText()).isEqualTo("1234567890123456");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ccd_gw", "ccd_data"})
    void rejectsServicesOtherThanTheApprovedFrontendOnTheDraftApi(String callingService) throws Exception {
        allowUserToken();
        when(serviceAuth.getServiceName("Bearer other-test-token")).thenReturn(callingService);

        var response = send(draftRequest().header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", "other-test-token"));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(send(request("/drafts/1234567890123456/confirm-case-match").POST(HttpRequest.BodyPublishers.noBody())
            .header("Authorization", USER_TOKEN).header("ServiceAuthorization", "other-test-token")).statusCode())
            .isEqualTo(403);
        assertThat(send(request("/drafts/active").GET()
            .header("Authorization", USER_TOKEN).header("ServiceAuthorization", "other-test-token")).statusCode())
            .isEqualTo(403);
        verifyNoInteractions(draftCreationService, activeDraftDiscovery, draftActions);
    }

    @Test
    void requiresBothTokensForDiscovery() throws Exception {
        allowUserToken();
        allowFrontendToken();

        assertThat(send(request("/drafts/active").GET().header("Authorization", USER_TOKEN)).statusCode())
            .isEqualTo(401);
        assertThat(send(request("/drafts/active").GET().header("ServiceAuthorization", FRONTEND_TOKEN)).statusCode())
            .isEqualTo(401);
        verifyNoInteractions(draftCreationService, activeDraftDiscovery, draftActions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"citizen", "caseworker"})
    void returnsTheActiveDraftWithoutCachingIt(String role) throws Exception {
        allowDiscoveryRoles(role);
        allowFrontendToken();
        when(activeDraftDiscovery.findActive(USER_TOKEN)).thenReturn(Optional.of(
            new DraftStatus("1234567890123456", DivSearchState.Draft, null, null, true, false, null)));

        var response = send(discoveryRequest());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(json.readTree(response.body()).path("caseReference").asText()).isEqualTo("1234567890123456");
    }

    @Test
    void readsTheRequestedDraftWithTheRequesterTokenAndDisablesCaching() throws Exception {
        allowUserToken();
        allowFrontendToken();
        when(draftActions.get(CASE_REFERENCE, USER_TOKEN)).thenReturn(
            new DraftStatus(CASE_REFERENCE, DivSearchState.Draft, null, null, true, false, null));

        var response = send(authorisedRequest(REQUEST_PATH).GET());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(json.readTree(response.body()).path("caseReference").asText()).isEqualTo(CASE_REFERENCE);
    }

    @Test
    void returnsTheServerRecordedSearchResult() throws Exception {
        allowUserToken();
        allowFrontendToken();
        var match = new DraftStatus.SourceMatch("12345678901234", Source.FAMILYMAN);
        var latest = new DraftStatus.SearchResult(SEARCH_ID, CaseSearchOutcome.MATCHED, match);
        when(draftActions.recordSearch(eq(CASE_REFERENCE), eq(USER_TOKEN), any())).thenReturn(
            new DraftStatus(CASE_REFERENCE, DivSearchState.Draft, null, null, true, false, latest));

        var response = send(actionRequest("/case-searches",
            "{\"searchId\":\"" + SEARCH_ID + "\",\"reference\":\"1234-5678901234\"}"));

        assertThat(response.statusCode()).isEqualTo(200);
        var body = json.readTree(response.body());
        assertThat(body.at("/latestSearch/searchId").asText()).isEqualTo(SEARCH_ID);
        assertThat(body.at("/latestSearch/outcome").asText()).isEqualTo("MATCHED");
        assertThat(body.at("/latestSearch/sourceCase/source").asText()).isEqualTo("FAMILYMAN");
        var input = ArgumentCaptor.forClass(CaseSearchRequest.class);
        verify(draftActions).recordSearch(eq(CASE_REFERENCE), eq(USER_TOKEN), input.capture());
        assertThat(input.getValue().getSearchId()).isEqualTo(SEARCH_ID);
        assertThat(input.getValue().getReference()).isEqualTo("1234-5678901234");
    }

    @Test
    void returnsTheConfirmedRequestAndThenTheCancelledRequest() throws Exception {
        allowUserToken();
        allowFrontendToken();
        var match = new DraftStatus.SourceMatch("12345678901234", Source.FAMILYMAN);
        when(draftActions.confirmMatch(CASE_REFERENCE, USER_TOKEN, SEARCH_ID)).thenReturn(
            new DraftStatus(CASE_REFERENCE, DivSearchState.AwaitingPayment, match, null, true, true, null));
        when(draftActions.cancel(CASE_REFERENCE, USER_TOKEN)).thenReturn(
            new DraftStatus(CASE_REFERENCE, DivSearchState.Cancelled, match, null, false, false, null));

        var confirmation = send(actionRequest("/confirm-case-match", "{\"searchId\":\"" + SEARCH_ID + "\"}"));
        assertThat(confirmation.statusCode()).isEqualTo(200);
        assertThat(json.readTree(confirmation.body()).path("state").asText()).isEqualTo("AwaitingPayment");
        assertThat(json.readTree(confirmation.body()).path("canStartPayment").asBoolean()).isTrue();

        var cancellation = send(authorisedRequest(REQUEST_PATH + "/cancel").POST(HttpRequest.BodyPublishers.noBody()));
        assertThat(cancellation.statusCode()).isEqualTo(200);
        assertThat(json.readTree(cancellation.body()).path("state").asText()).isEqualTo("Cancelled");
        assertThat(json.readTree(cancellation.body()).path("canStartPayment").asBoolean()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = {
            "/case-searches | {\"searchId\":\"not-a-search-id\",\"reference\":\"1234\"}",
            "/confirm-case-match | {\"searchId\":\"not-a-search-id\"}"
        }
    )
    void rejectsAnInvalidSearchIdBeforeCallingTheDraftService(String action, String body) throws Exception {
        allowUserToken();
        allowFrontendToken();

        var invalid = send(actionRequest(action, body));

        assertThat(invalid.statusCode()).isEqualTo(400);
        verifyNoInteractions(draftActions);
    }

    @Test
    void distinguishesAnEmptySearchFromAProblem() throws Exception {
        allowDiscoveryRoles("citizen");
        allowFrontendToken();
        when(activeDraftDiscovery.findActive(USER_TOKEN)).thenReturn(Optional.empty());

        var response = send(discoveryRequest());

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    }

    @Test
    void passesTheRestartExclusionToTheServiceWithTheRequesterToken() throws Exception {
        allowDiscoveryRoles("citizen");
        allowFrontendToken();
        when(activeDraftDiscovery.findActive(USER_TOKEN, "1234567890123456")).thenReturn(Optional.empty());

        var response = send(request("/drafts/active?excludeCancelledReference=1234567890123456").GET()
            .header("Authorization", USER_TOKEN).header("ServiceAuthorization", FRONTEND_TOKEN));

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    }

    @Test
    void returnsASafeProblemWhenDiscoveryIsUnavailable() throws Exception {
        allowDiscoveryRoles("citizen");
        allowFrontendToken();
        when(activeDraftDiscovery.findActive(USER_TOKEN))
            .thenThrow(new DraftException(DraftException.Code.ACTIVE_DRAFT_LOOKUP_UNAVAILABLE,
                new IllegalStateException(PRIVATE_ERROR)));

        var response = send(discoveryRequest());

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
            value -> assertThat(value).startsWith("application/problem+json"));
        assertThat(json.readTree(response.body()).path("code").asText()).isEqualTo("ACTIVE_DRAFT_LOOKUP_UNAVAILABLE");
        assertThat(response.body()).doesNotContain(PRIVATE_ERROR);
    }

    @ParameterizedTest
    @ValueSource(strings = {"caseworker-divorce-systemupdate", "caseworker-divorce-superuser"})
    void doesNotRunDiscoveryWithAPrivilegedRoleEvenIfTheUserHasAnotherRole(String privilegedRole)
        throws Exception {
        allowFrontendToken();
        allowDiscoveryRoles(privilegedRole);
        assertThat(send(discoveryRequest()).statusCode()).isEqualTo(403);
        allowDiscoveryRoles("citizen", privilegedRole);
        assertThat(send(discoveryRequest()).statusCode()).isEqualTo(403);
        allowDiscoveryRoles("caseworker", privilegedRole);
        assertThat(send(discoveryRequest()).statusCode()).isEqualTo(403);
        verifyNoInteractions(draftCreationService, activeDraftDiscovery, draftActions);
    }

    @ParameterizedTest
    @CsvSource(
        {
            "WORKFLOW_UNAVAILABLE, 503, Case service is temporarily unavailable",
            "DRAFT_CREATION_UNCONFIRMED, 502, CCD draft creation could not be confirmed",
            "DRAFT_ACCESS_PENDING, 502, Draft created but requester access is pending"
        }
    )
    void returnsSafeProblemDetailsForDraftFailures(DraftException.Code code, int status, String detail)
        throws Exception {
        allowUserToken();
        allowFrontendToken();
        when(draftCreationService.createFor("synthetic-caseworker"))
            .thenThrow(new DraftException(code, new IllegalStateException(PRIVATE_ERROR)));

        var response = send(draftRequest().header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", FRONTEND_TOKEN));

        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
            value -> assertThat(value).startsWith("application/problem+json"));
        var problem = json.readTree(response.body());
        assertThat(problem.path("code").asText()).isEqualTo(code.name());
        assertThat(problem.path("status").asInt()).isEqualTo(status);
        assertThat(problem.path("detail").asText()).isEqualTo(detail);
        assertThat(response.body()).doesNotContain(PRIVATE_ERROR);
    }

    @Test
    void doesNotExposeTheSimulatorInThePackagedApplication() throws Exception {
        allowDiscoveryRoles("citizen");
        allowFrontendToken();

        var response = send(request("/drafts/1234567890123456/simulate-payment-success")
            .POST(HttpRequest.BodyPublishers.noBody())
            .header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", FRONTEND_TOKEN));

        assertThat(response.statusCode()).isEqualTo(404);
        verifyNoInteractions(draftCreationService, activeDraftDiscovery, draftActions);
    }

    private HttpRequest.Builder draftRequest() {
        return request("/drafts").POST(HttpRequest.BodyPublishers.noBody());
    }

    private HttpRequest.Builder actionRequest(String action, String body) {
        return authorisedRequest(REQUEST_PATH + action).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    }

    private HttpRequest.Builder authorisedRequest(String path) {
        return request(path).header("Authorization", USER_TOKEN).header("ServiceAuthorization", FRONTEND_TOKEN);
    }

    private HttpRequest.Builder discoveryRequest() {
        return request("/drafts/active").GET().header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", FRONTEND_TOKEN);
    }

    private void allowDiscoveryRoles(String... roles) {
        when(idamApi.retrieveUserInfo(USER_TOKEN))
            .thenReturn(UserInfo.builder().uid("synthetic-requester").roles(List.of(roles)).build());
    }
}
