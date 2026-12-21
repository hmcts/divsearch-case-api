package uk.gov.hmcts.reform.divsearch.draft;

import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGenerator;
import uk.gov.hmcts.reform.ccd.client.model.CaseDetails;
import uk.gov.hmcts.reform.ccd.client.model.StartEventResponse;
import uk.gov.hmcts.reform.divsearch.ccd.CcdApi;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchRequest;
import uk.gov.hmcts.reform.divsearch.ccd.model.CaseSearchOutcome;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static uk.gov.hmcts.reform.divsearch.citizen.event.CancelRequest.CANCEL_REQUEST;
import static uk.gov.hmcts.reform.divsearch.citizen.event.ConfirmCaseMatch.CONFIRM_CASE_MATCH;
import static uk.gov.hmcts.reform.divsearch.citizen.event.RecordCaseSearch.RECORD_CASE_SEARCH;

class DraftActionsTest {
    private static final String CASE_TYPE = "DIV_SEARCH-47";
    private static final String CASE_REFERENCE = "1234567890123456";
    private static final String SERVICE_TOKEN = "Bearer case-api-service-token";
    private static final String REQUESTER_TOKEN = "Bearer requester-token";
    private static final String SEARCH_ID = "20000000-0000-4000-8000-000000000000";
    private static final Map<String, String> SOURCE = Map.of("reference", "00001234567890", "source", "FAMILYMAN");

    private final CcdApi ccdApi = mock(CcdApi.class);
    private final AuthTokenGenerator authTokenGenerator = mock(AuthTokenGenerator.class);
    private final DraftActions service = new DraftActions(
        new CcdDraftGateway(ccdApi, authTokenGenerator, new ObjectMapper(), "47"));

    @BeforeEach
    void supplyServiceToken() {
        when(authTokenGenerator.generate()).thenReturn(SERVICE_TOKEN);
    }

    @Test
    void recognisesTheSavedPreparationAfterLosingTheCcdResponse() {
        var draft = stubTimedOutPreparation();
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE)).thenReturn(draft,
            draft.toBuilder().state("AwaitingPayment")
                .data(Map.of("sourceCase", SOURCE, "confirmedSearchId", SEARCH_ID)).build());

        var result = service.confirmMatch(CASE_REFERENCE, REQUESTER_TOKEN, SEARCH_ID);

        assertThat(result.state()).isEqualTo(DivSearchState.AwaitingPayment);
        assertThat(result.sourceCase().reference()).isEqualTo(SOURCE.get("reference"));
        assertThat(result.canStartPayment()).isTrue();
        verify(ccdApi).submitDraftEvent(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_REFERENCE), any());
    }

    @Test
    void reportsAnUnconfirmedPreparationWithoutSubmittingAgainWhenTheDraftIsStillUnchanged() {
        stubTimedOutPreparation();

        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(
                () -> service.confirmMatch(CASE_REFERENCE, REQUESTER_TOKEN, SEARCH_ID))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(DraftException.Code.REQUEST_UPDATE_UNCONFIRMED));
        verify(ccdApi).submitDraftEvent(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_REFERENCE), any());
    }

    @Test
    void doesNotStartAnotherConfirmationWhenADifferentSearchHasAlreadyBeenConfirmed() {
        var awaitingPayment = details("AwaitingPayment", Map.of("sourceCase", SOURCE,
            "confirmedSearchId", "30000000-0000-4000-8000-000000000000"));
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE)).thenReturn(awaitingPayment);

        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.confirmMatch(CASE_REFERENCE, REQUESTER_TOKEN, SEARCH_ID))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(DraftException.Code.REQUEST_CONFLICT));
        verify(ccdApi).getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE);
        verifyNoMoreInteractions(ccdApi);
    }

    @Test
    void returnsTheSavedSearchWhenCcdConfirmsAnExactReplay() {
        var search = new CaseSearchRequest();
        search.setSearchId(SEARCH_ID);
        search.setReference(SOURCE.get("reference"));
        var draft = details("Draft",
            Map.of("latestCaseSearch", Map.of("searchId", SEARCH_ID, "outcome", "MATCHED", "sourceCase", SOURCE)));
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE)).thenReturn(draft);
        when(ccdApi.startEvent(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE, RECORD_CASE_SEARCH))
            .thenReturn(StartEventResponse.builder().token("search-token").build());
        var replay = mock(FeignException.class);
        when(replay.status()).thenReturn(422);
        when(replay.contentUTF8()).thenReturn("{\"callbackErrors\":[\"CASE_SEARCH_ALREADY_RECORDED\"]}");
        doThrow(replay).when(ccdApi).submitDraftEvent(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_REFERENCE),
            any());

        var result = service.recordSearch(CASE_REFERENCE, REQUESTER_TOKEN, search);

        assertThat(result.latestSearch().searchId()).isEqualTo(SEARCH_ID);
        assertThat(result.latestSearch().sourceCase().reference()).isEqualTo(SOURCE.get("reference"));
        verify(ccdApi).submitDraftEvent(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_REFERENCE), any());
    }

    @Test
    void submitsNewSearchesButRejectsCcdValidationConflicts() {
        var search = new CaseSearchRequest();
        search.setSearchId(SEARCH_ID);
        search.setReference(SOURCE.get("reference"));
        var draft = details("Draft", Map.of());
        var searched = details("Draft", Map.of("latestCaseSearch", Map.of(
            "searchId", SEARCH_ID, "outcome", "NO_MATCH")));
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE)).thenReturn(draft, searched);
        when(ccdApi.startEvent(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE, RECORD_CASE_SEARCH))
            .thenReturn(StartEventResponse.builder().token("search-token").build());

        var result = service.recordSearch(CASE_REFERENCE, REQUESTER_TOKEN, search);
        assertThat(result.latestSearch().searchId()).isEqualTo(SEARCH_ID);
        assertThat(result.latestSearch().outcome()).isEqualTo(CaseSearchOutcome.NO_MATCH);
        assertThat(result.latestSearch().sourceCase()).isNull();

        var conflict = mock(FeignException.class);
        when(conflict.status()).thenReturn(409);
        doThrow(conflict).when(ccdApi).submitDraftEvent(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_REFERENCE),
            any());

        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.recordSearch(CASE_REFERENCE, REQUESTER_TOKEN, search))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(DraftException.Code.REQUEST_CONFLICT));
    }

    @Test
    void readsTheSavedDraftAndReportsAnUnconfirmedCancellationIfCcdDoesNotChangeIt() {
        var draft = details("Draft", Map.of());
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE)).thenReturn(draft);
        when(ccdApi.startEvent(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE, CANCEL_REQUEST))
            .thenReturn(StartEventResponse.builder().token("cancel-token").build());

        assertThat(service.get(CASE_REFERENCE, REQUESTER_TOKEN).state()).isEqualTo(DivSearchState.Draft);
        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.cancel(CASE_REFERENCE, REQUESTER_TOKEN))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(DraftException.Code.REQUEST_UPDATE_UNCONFIRMED));
        verify(ccdApi).submitDraftEvent(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_REFERENCE), any());
    }

    @Test
    void refusesToSubmitCancellationFromCompleted() {
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE))
            .thenReturn(details("Completed", Map.of()));

        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.cancel(CASE_REFERENCE, REQUESTER_TOKEN))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(DraftException.Code.REQUEST_CONFLICT));
        verify(ccdApi).getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE);
        verifyNoMoreInteractions(ccdApi);
    }

    @Test
    void readsBackCancellationAfterLosingTheResponseAndDoesNotSubmitItAgain() {
        var awaitingPayment = details("AwaitingPayment", Map.of("sourceCase", SOURCE));
        var cancelled = details("Cancelled", Map.of("sourceCase", SOURCE));
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE)).thenReturn(awaitingPayment, cancelled);
        when(ccdApi.startEvent(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE, CANCEL_REQUEST))
            .thenReturn(StartEventResponse.builder().token("cancel-token").build());
        var timeout = mock(FeignException.class);
        when(timeout.status()).thenReturn(-1);
        doThrow(timeout).when(ccdApi).submitDraftEvent(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_REFERENCE),
            any());

        var result = service.cancel(CASE_REFERENCE, REQUESTER_TOKEN);
        var replay = service.cancel(CASE_REFERENCE, REQUESTER_TOKEN);

        assertThat(result.state()).isEqualTo(DivSearchState.Cancelled);
        assertThat(result.canCancel()).isFalse();
        assertThat(result.canStartPayment()).isFalse();
        assertThat(replay).isEqualTo(result);
        verify(ccdApi).startEvent(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE, CANCEL_REQUEST);
        verify(ccdApi).submitDraftEvent(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_REFERENCE), any());
    }

    @Test
    void doesNotSubmitOrReadBackWhenCcdDoesNotIssueAnEventToken() {
        var draft = CaseDetails.builder().caseTypeId(CASE_TYPE).jurisdiction("DIVORCE").state("Draft").build();
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE)).thenReturn(draft);
        when(ccdApi.startEvent(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE, CONFIRM_CASE_MATCH))
            .thenReturn(StartEventResponse.builder().build());

        assertThatExceptionOfType(DraftException.class)
            .isThrownBy(() -> service.confirmMatch(CASE_REFERENCE, REQUESTER_TOKEN, SEARCH_ID))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(DraftException.Code.REQUEST_UPDATE_UNCONFIRMED));
        verify(ccdApi).getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE);
        verify(ccdApi).startEvent(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE, CONFIRM_CASE_MATCH);
        verifyNoMoreInteractions(ccdApi);
    }

    @Test
    void reportsWorkflowUnavailableWhenOutboundS2sFailsBeforeReadingADraft() {
        when(authTokenGenerator.generate()).thenThrow(mock(FeignException.ServiceUnavailable.class));

        assertThatExceptionOfType(DraftException.class).isThrownBy(() -> service.get(CASE_REFERENCE, REQUESTER_TOKEN))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(DraftException.Code.WORKFLOW_UNAVAILABLE));
        verifyNoInteractions(ccdApi);
    }

    private CaseDetails stubTimedOutPreparation() {
        var draft = CaseDetails.builder().caseTypeId(CASE_TYPE).jurisdiction("DIVORCE").state("Draft")
            .data(Map.of("latestCaseSearch", Map.of("searchId", SEARCH_ID, "outcome", "MATCHED", "sourceCase", SOURCE)))
            .build();
        when(ccdApi.getCase(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE)).thenReturn(draft);
        when(ccdApi.startEvent(REQUESTER_TOKEN, SERVICE_TOKEN, CASE_REFERENCE, CONFIRM_CASE_MATCH))
            .thenReturn(StartEventResponse.builder().token("prepare-token").build());
        var timeout = mock(FeignException.class);
        when(timeout.status()).thenReturn(-1);
        doThrow(timeout).when(ccdApi).submitDraftEvent(eq(REQUESTER_TOKEN), eq(SERVICE_TOKEN), eq(CASE_REFERENCE),
            any());
        return draft;
    }

    private CaseDetails details(String state, Map<String, Object> data) {
        return CaseDetails.builder().caseTypeId(CASE_TYPE).jurisdiction("DIVORCE").state(state).data(data).build();
    }
}
