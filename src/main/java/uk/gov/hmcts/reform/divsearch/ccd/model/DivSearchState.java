package uk.gov.hmcts.reform.divsearch.ccd.model;

import uk.gov.hmcts.ccd.sdk.api.CCD;

public enum DivSearchState {
    Draft,
    @CCD(label = "Awaiting payment")
    AwaitingPayment,
    Completed,
    Cancelled
}
