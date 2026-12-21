package uk.gov.hmcts.reform.divsearch.draft;

import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGenerator;
import uk.gov.hmcts.reform.ccd.client.model.CaseDetails;
import uk.gov.hmcts.reform.ccd.client.model.SearchResult;
import uk.gov.hmcts.reform.divsearch.ccd.CcdApi;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class ActiveDraftDiscoveryTest {
    private static final String CASE_TYPE = "DIV_SEARCH-47";
    private static final String CASE_REFERENCE = "1234567890123456";
    private static final String SERVICE_TOKEN = "Bearer case-api-service-token";
    private static final String REQUESTER_TOKEN = "Bearer requester-token";
    private static final String SEARCH_ID = "20000000-0000-4000-8000-000000000000";
    private static final Map<String, String> SOURCE = Map.of("reference", "00001234567890", "source", "FAMILYMAN");

    private final CcdApi ccdApi = mock(CcdApi.class);
    private final AuthTokenGenerator authTokenGenerator = mock(AuthTokenGenerator.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ActiveDraftDiscovery service = new ActiveDraftDiscovery(
        new CcdDraftGateway(ccdApi, authTokenGenerator, objectMapper, "47"), objectMapper);

    @BeforeEach
    void supplyServiceToken() {
        when(authTokenGenerator.generate()).thenReturn(SERVICE_TOKEN);
    }

    @Test
    void projectsTheLatestIndexedPreviewHitUsingOnlyOneRequesterSearch() throws Exception {
        indexReturns(2, CaseDetails.builder().id(Long.valueOf(CASE_REFERENCE)).caseTypeId(CASE_TYPE)
            .jurisdiction("DIVORCE").state("AwaitingPayment").data(Map.of(
                "sourceCase", SOURCE, "paymentRequested", "Yes",
                "latestCaseSearch", Map.of("searchId", SEARCH_ID, "outcome", "MATCHED", "sourceCase", SOURCE)))
            .build());

        var result = service.findActive(REQUESTER_TOKEN).orElseThrow();

        assertThat(result.caseReference()).isEqualTo(CASE_REFERENCE);
        assertThat(result.state()).isEqualTo(DivSearchState.AwaitingPayment);
        assertThat(result.sourceCase().reference()).isEqualTo(SOURCE.get("reference"));
        assertThat(result.latestSearch().searchId()).isEqualTo(SEARCH_ID);
        assertThat(result.canCancel()).isFalse();
        assertThat(result.canStartPayment()).isFalse();
        var query = ArgumentCaptor.forClass(String.class);
        verify(ccdApi).searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE), query.capture());
        var queryBody = new ObjectMapper().readTree(query.getValue());
        assertThat(queryBody.path("supplementary_data").isArray()).isTrue();
        assertThat(queryBody.path("supplementary_data")).isEmpty();
        var body = queryBody.path("native_es_query");
        assertThat(body.path("size").asInt()).isEqualTo(1);
        assertThat(body.at("/sort/0/last_modified").asText()).isEqualTo("desc");
        assertThat(body.at("/sort/1/reference.keyword").asText()).isEqualTo("desc");
        assertThat(body.at("/query/terms/state.keyword"))
            .extracting(node -> node.asText()).containsExactly("draft", "awaitingpayment");
        assertThat(body.path("_source")).extracting(node -> node.asText()).containsExactlyInAnyOrder(
            "data.sourceCase.reference", "data.sourceCase.source", "data.paymentStatus", "data.paymentRequested",
            "data.latestCaseSearch.searchId", "data.latestCaseSearch.outcome",
            "data.latestCaseSearch.sourceCase.reference", "data.latestCaseSearch.sourceCase.source");
        verifyNoMoreInteractions(ccdApi);
    }

    @Test
    void returnsNoActiveDraftForAnEmptySearch() {
        indexReturns(0);
        assertThat(service.findActive(REQUESTER_TOKEN)).isEmpty();
    }

    @Test
    void verifiesTheCancellationBeforeExcludingThatReferenceFromTheRankedSearch() throws Exception {
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenReturn(CaseDetails.builder().caseTypeId(CASE_TYPE).jurisdiction("DIVORCE").state("Cancelled").build());
        indexReturns(0);

        assertThat(service.findActive(REQUESTER_TOKEN, CASE_REFERENCE)).isEmpty();

        var query = ArgumentCaptor.forClass(String.class);
        var calls = inOrder(ccdApi);
        calls.verify(ccdApi).getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE);
        calls.verify(ccdApi).searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE), query.capture());
        var nativeQuery = new ObjectMapper().readTree(query.getValue()).path("native_es_query");
        assertThat(nativeQuery.at("/query/bool/must_not/term/reference.keyword").asText()).isEqualTo(CASE_REFERENCE);
        assertThat(nativeQuery.at("/query/bool/filter/terms/state.keyword")).extracting(node -> node.asText())
            .containsExactly("draft", "awaitingpayment");
        assertThat(nativeQuery.path("size").asInt()).isEqualTo(1);
        calls.verifyNoMoreInteractions();
    }

    @Test
    void doesNotSearchWhenTheExcludedRequestIsStillActive() {
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenReturn(CaseDetails.builder().caseTypeId(CASE_TYPE).jurisdiction("DIVORCE").state("Draft").build());

        assertExclusionError(DraftException.Code.REQUEST_CONFLICT);
    }

    @Test
    void doesNotSearchWhenTheExcludedRequestIsNotVisibleToTheRequester() {
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenThrow(mock(FeignException.NotFound.class));

        assertExclusionError(DraftException.Code.REQUEST_NOT_FOUND);
    }

    @Test
    void doesNotExcludeACancelledRequestFromAnotherCaseType() {
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenReturn(CaseDetails.builder().caseTypeId("DIV_SEARCH").jurisdiction("DIVORCE")
                .state("Cancelled").build());

        assertExclusionError(DraftException.Code.REQUEST_NOT_FOUND);
    }

    @Test
    void doesNotSearchWhenCcdCannotVerifyTheCancellation() {
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenThrow(mock(FeignException.ServiceUnavailable.class));

        assertExclusionError(DraftException.Code.ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
    }

    @Test
    void rejectsMalformedExclusionsWithoutCallingCcd() {
        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.findActive(REQUESTER_TOKEN, "not-a-case-reference"))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(DraftException.Code.REQUEST_NOT_FOUND));
        verifyNoInteractions(authTokenGenerator, ccdApi);
    }

    @Test
    void treatsAnIncompleteResponseWithoutItsHitAsUnavailable() {
        indexReturns(1);
        assertDiscoveryUnavailable();
    }

    @Test
    void rejectsAnUnexpectedTerminalHit() {
        indexReturns(1, CaseDetails.builder().id(Long.valueOf(CASE_REFERENCE)).caseTypeId(CASE_TYPE)
            .jurisdiction("DIVORCE").state("Cancelled").build());
        assertDiscoveryUnavailable();
    }

    @Test
    void treatsACcdSearchFailureAsUnavailableRatherThanEmpty() {
        when(ccdApi.searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE), any(String.class)))
            .thenThrow(mock(FeignException.ServiceUnavailable.class));

        assertDiscoveryUnavailable();
    }

    @Test
    void treatsAnOutboundS2sFailureAsAnUnavailableLookup() {
        when(authTokenGenerator.generate()).thenThrow(mock(FeignException.ServiceUnavailable.class));

        assertDiscoveryUnavailable();
        verifyNoInteractions(ccdApi);
    }

    private void indexReturns(int total, CaseDetails... hits) {
        when(ccdApi.searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE), any(String.class)))
            .thenReturn(SearchResult.builder().total(total).cases(List.of(hits)).build());
    }

    private void assertDiscoveryUnavailable() {
        assertThatExceptionOfType(DraftException.class).isThrownBy(() -> service.findActive(REQUESTER_TOKEN))
            .satisfies(error -> assertThat(error.getCode())
                .isEqualTo(DraftException.Code.ACTIVE_DRAFT_LOOKUP_UNAVAILABLE));
    }

    private void assertExclusionError(DraftException.Code code) {
        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.findActive(REQUESTER_TOKEN, CASE_REFERENCE))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(code));
        verify(ccdApi).getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE);
        verifyNoMoreInteractions(ccdApi);
    }
}
