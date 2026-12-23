package uk.gov.hmcts.reform.divsearch.draft;

import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGenerator;
import uk.gov.hmcts.reform.ccd.client.CaseAssignmentApi;
import uk.gov.hmcts.reform.ccd.client.model.CaseAssignmentUserRole;
import uk.gov.hmcts.reform.ccd.client.model.CaseAssignmentUserRolesResource;
import uk.gov.hmcts.reform.ccd.client.model.CaseDetails;
import uk.gov.hmcts.reform.ccd.client.model.SearchResult;
import uk.gov.hmcts.reform.divsearch.ccd.CcdApi;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class ActiveDraftDiscoveryTest {
    private static final String CASE_TYPE = "DIV_SEARCH-47";
    private static final String CASE_REFERENCE = "1234567890123456";
    private static final String SERVICE_TOKEN = "Bearer case-api-service-token";
    private static final String REQUESTER_TOKEN = "Bearer requester-token";
    private static final String REQUESTER_ID = "verified-requester";
    private static final String OTHER_REFERENCE = "2222222222222222";
    private static final String SEARCH_ID = "20000000-0000-4000-8000-000000000000";
    private static final Map<String, String> SOURCE = Map.of("reference", "00001234567890", "source", "FAMILYMAN");

    private final CcdApi ccdApi = mock(CcdApi.class);
    private final CaseAssignmentApi assignments = mock(CaseAssignmentApi.class);
    private final AuthTokenGenerator authTokenGenerator = mock(AuthTokenGenerator.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ActiveDraftDiscovery service = new ActiveDraftDiscovery(
        new CcdDraftGateway(ccdApi, authTokenGenerator, objectMapper, "47"), new DraftOwnership(assignments),
        objectMapper);

    @BeforeEach
    void supplyServiceToken() {
        when(authTokenGenerator.generate()).thenReturn(SERVICE_TOKEN);
    }

    @Test
    void projectsTheLatestAssignedPreviewHitEvenWhenCcdReturnsANewerUnassignedCase() throws Exception {
        allowCreator(CASE_REFERENCE);
        indexReturns(2, draft(OTHER_REFERENCE),
            CaseDetails.builder().id(Long.valueOf(CASE_REFERENCE)).caseTypeId(CASE_TYPE)
                .jurisdiction("DIVORCE").state("AwaitingPayment").data(Map.of(
                    "sourceCase", SOURCE, "paymentRequested", "Yes",
                    "latestCaseSearch", Map.of("searchId", SEARCH_ID, "outcome", "MATCHED", "sourceCase", SOURCE)))
                .build());

        var result = service.findActive(REQUESTER_TOKEN, REQUESTER_ID, null).orElseThrow();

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
        assertThat(body.path("size").asInt()).isEqualTo(25);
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
        assertThat(service.findActive(REQUESTER_TOKEN, REQUESTER_ID, null)).isEmpty();
    }

    @Test
    void verifiesTheCancellationBeforeExcludingThatReferenceFromTheRankedSearch() throws Exception {
        allowCreator(CASE_REFERENCE);
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenReturn(CaseDetails.builder().caseTypeId(CASE_TYPE).jurisdiction("DIVORCE").state("Cancelled").build());
        indexReturns(0);

        assertThat(service.findActive(REQUESTER_TOKEN, REQUESTER_ID, CASE_REFERENCE)).isEmpty();

        var query = ArgumentCaptor.forClass(String.class);
        var calls = inOrder(ccdApi);
        calls.verify(ccdApi).getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE);
        calls.verify(ccdApi).searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE), query.capture());
        var nativeQuery = new ObjectMapper().readTree(query.getValue()).path("native_es_query");
        assertThat(nativeQuery.at("/query/bool/must_not/term/reference.keyword").asText()).isEqualTo(CASE_REFERENCE);
        assertThat(nativeQuery.at("/query/bool/filter/terms/state.keyword")).extracting(node -> node.asText())
            .containsExactly("draft", "awaitingpayment");
        assertThat(nativeQuery.path("size").asInt()).isEqualTo(25);
        calls.verifyNoMoreInteractions();
    }

    @Test
    void doesNotSearchWhenTheExcludedRequestIsStillActive() {
        allowCreator(CASE_REFERENCE);
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenReturn(CaseDetails.builder().caseTypeId(CASE_TYPE).jurisdiction("DIVORCE").state("Draft").build());

        assertExclusionError(DraftException.Code.REQUEST_CONFLICT);
    }

    @Test
    void doesNotSearchWhenTheExcludedRequestIsNotVisibleToTheRequester() {
        allowCreator(CASE_REFERENCE);
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenThrow(mock(FeignException.NotFound.class));

        assertExclusionError(DraftException.Code.REQUEST_NOT_FOUND);
    }

    @Test
    void doesNotExcludeACancelledRequestFromAnotherCaseType() {
        allowCreator(CASE_REFERENCE);
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenReturn(CaseDetails.builder().caseTypeId("DIV_SEARCH").jurisdiction("DIVORCE")
                .state("Cancelled").build());

        assertExclusionError(DraftException.Code.REQUEST_NOT_FOUND);
    }

    @Test
    void doesNotSearchWhenCcdCannotVerifyTheCancellation() {
        allowCreator(CASE_REFERENCE);
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenThrow(mock(FeignException.ServiceUnavailable.class));

        assertExclusionError(DraftException.Code.ACTIVE_DRAFT_LOOKUP_UNAVAILABLE);
    }

    @Test
    void rejectsMalformedExclusionsWithoutCallingCcd() {
        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.findActive(REQUESTER_TOKEN, REQUESTER_ID, "not-a-case-reference"))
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
        allowCreator(CASE_REFERENCE);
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

    @Test
    void looksPastTheFirstPageWhenNoneOfItsCasesAreAssigned() {
        when(ccdApi.searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE), any(String.class)))
            .thenReturn(SearchResult.builder().total(26).cases(fullUnassignedPage()).build(),
                SearchResult.builder().total(26).cases(List.of(draft(CASE_REFERENCE))).build());
        allowCreator(CASE_REFERENCE);

        assertThat(service.findActive(REQUESTER_TOKEN, REQUESTER_ID, null).orElseThrow().caseReference())
            .isEqualTo(CASE_REFERENCE);
        verify(ccdApi).searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE),
            contains("\"from\": 25"));
    }

    @Test
    void reportsUnavailableWhenTheCandidateCountShrinksBeforeTheNextPage() {
        when(ccdApi.searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE), any(String.class)))
            .thenReturn(SearchResult.builder().total(26).cases(fullUnassignedPage()).build(),
                SearchResult.builder().total(25).cases(List.of()).build());
        allowCreator(CASE_REFERENCE);

        assertDiscoveryUnavailable();
    }

    @Test
    void reportsUnavailableIfNoAssignmentIsFoundWithinTheCcdResultWindow() {
        when(ccdApi.searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE), any(String.class)))
            .thenReturn(SearchResult.builder().total(10_001).cases(fullUnassignedPage()).build());
        allowCreator(CASE_REFERENCE);

        assertDiscoveryUnavailable();
        verify(ccdApi, times(400)).searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE),
            any(String.class));
    }

    @Test
    void rejectsSearchHitsWithoutACaseReference() {
        indexReturns(1, CaseDetails.builder().caseTypeId(CASE_TYPE).jurisdiction("DIVORCE").state("Draft").build());

        assertDiscoveryUnavailable();
        verifyNoInteractions(assignments);
    }

    @Test
    void broadVisibilityAndAssignmentsForAnotherActorOrRoleDoNotGrantOwnership() {
        indexReturns(1, draft(OTHER_REFERENCE));
        when(assignments.getUserRoles(REQUESTER_TOKEN, SERVICE_TOKEN, List.of(OTHER_REFERENCE), List.of(REQUESTER_ID)))
            .thenReturn(CaseAssignmentUserRolesResource.builder().caseAssignmentUserRoles(List.of(
                assignment(OTHER_REFERENCE, "someone-else", "[CREATOR]"),
                assignment(OTHER_REFERENCE, REQUESTER_ID, "[OTHER]"),
                assignment(CASE_REFERENCE, REQUESTER_ID, "[CREATOR]"))).build());

        assertThat(service.findActive(REQUESTER_TOKEN, REQUESTER_ID, null)).isEmpty();
        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.findActive(REQUESTER_TOKEN, REQUESTER_ID, OTHER_REFERENCE))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(DraftException.Code.REQUEST_NOT_FOUND));
        verify(ccdApi, never()).getCase(REQUESTER_TOKEN, SERVICE_TOKEN, OTHER_REFERENCE);
    }

    @Test
    void reportsAnUnavailableLookupWhenCcdCannotVerifyOwnership() {
        indexReturns(1, draft(CASE_REFERENCE));
        when(assignments.getUserRoles(REQUESTER_TOKEN, SERVICE_TOKEN, List.of(CASE_REFERENCE), List.of(REQUESTER_ID)))
            .thenThrow(mock(FeignException.ServiceUnavailable.class));

        assertDiscoveryUnavailable();
    }

    @Test
    void treatsAMissingCaseRoleResponseAsUnavailable() {
        indexReturns(1, draft(CASE_REFERENCE));

        assertDiscoveryUnavailable();
    }

    private List<CaseDetails> fullUnassignedPage() {
        return IntStream.range(0, 25).mapToObj(index -> draft("99999999999999%02d".formatted(index))).toList();
    }

    private CaseDetails draft(String reference) {
        return CaseDetails.builder().id(Long.valueOf(reference)).jurisdiction("DIVORCE").caseTypeId(CASE_TYPE)
            .state("Draft").build();
    }

    private void allowCreator(String reference) {
        when(assignments.getUserRoles(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), anyList(), eq(List.of(REQUESTER_ID))))
            .thenAnswer(call -> call.<List<String>>getArgument(2).contains(reference)
                ? CaseAssignmentUserRolesResource.builder()
                    .caseAssignmentUserRoles(List.of(assignment(reference, REQUESTER_ID, "[CREATOR]"))).build()
                : CaseAssignmentUserRolesResource.builder().caseAssignmentUserRoles(List.of()).build());
    }

    private CaseAssignmentUserRole assignment(String reference, String userId, String role) {
        return CaseAssignmentUserRole.builder().caseDataId(reference).userId(userId).caseRole(role).build();
    }

    private void indexReturns(int total, CaseDetails... hits) {
        when(ccdApi.searchCases(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_TYPE), any(String.class)))
            .thenReturn(SearchResult.builder().total(total).cases(List.of(hits)).build());
    }

    private void assertDiscoveryUnavailable() {
        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.findActive(REQUESTER_TOKEN, REQUESTER_ID, null))
            .satisfies(error -> assertThat(error.getCode())
                .isEqualTo(DraftException.Code.ACTIVE_DRAFT_LOOKUP_UNAVAILABLE));
    }

    private void assertExclusionError(DraftException.Code code) {
        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.findActive(REQUESTER_TOKEN, REQUESTER_ID, CASE_REFERENCE))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(code));
        verify(ccdApi).getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE);
        verifyNoMoreInteractions(ccdApi);
    }
}
