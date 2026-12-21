package uk.gov.hmcts.reform.divsearch.ccd.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import uk.gov.hmcts.ccd.sdk.api.HasLabel;
import uk.gov.hmcts.ccd.sdk.type.YesOrNo;

@Getter
@RequiredArgsConstructor
public enum PaymentStatus implements HasLabel {
    @JsonProperty("inProgress")
    IN_PROGRESS("In Progress"),
    @JsonProperty("success")
    SUCCESS("Success"),
    @JsonProperty("declined")
    DECLINED("Declined"),
    @JsonProperty("timedOut")
    TIMED_OUT("Timed out"),
    @JsonProperty("cancelled")
    CANCELLED("Cancelled"),
    @JsonProperty("error")
    ERROR("Error");

    private final String label;

    public static boolean isInProgressOrSuccessful(PaymentStatus status) {
        return status == IN_PROGRESS || status == SUCCESS;
    }

    public static boolean blocksNewPaymentOrCancellation(PaymentStatus status, YesOrNo paymentRequested) {
        return isInProgressOrSuccessful(status) || paymentRequested == YesOrNo.YES;
    }
}
