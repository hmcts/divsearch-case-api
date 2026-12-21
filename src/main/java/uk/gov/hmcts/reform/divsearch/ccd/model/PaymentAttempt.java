package uk.gov.hmcts.reform.divsearch.ccd.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import uk.gov.hmcts.ccd.sdk.api.CCD;
import uk.gov.hmcts.ccd.sdk.api.ComplexType;

@Getter
@Setter
@NoArgsConstructor
@ComplexType(name = "PaymentAttempt", generate = true)
public class PaymentAttempt {
    @CCD(label = "Payment reference")
    private String reference;

    @CCD(label = "Payment status")
    private PaymentStatus status;

    @CCD(label = "Created at")
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private LocalDateTime createdAt;

    @CCD(label = "Last updated at")
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private LocalDateTime lastUpdatedAt;

    PaymentAttempt(String reference, PaymentStatus status, LocalDateTime recordedAt) {
        this.reference = reference;
        this.status = status;
        createdAt = recordedAt;
        lastUpdatedAt = recordedAt;
    }

    void updateStatus(PaymentStatus outcome, LocalDateTime recordedAt) {
        if (status != outcome) {
            status = outcome;
            lastUpdatedAt = recordedAt;
        }
    }
}
