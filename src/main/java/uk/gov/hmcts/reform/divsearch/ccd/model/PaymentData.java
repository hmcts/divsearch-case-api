package uk.gov.hmcts.reform.divsearch.ccd.model;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.ccd.sdk.api.CCD;
import uk.gov.hmcts.ccd.sdk.type.FieldType;
import uk.gov.hmcts.ccd.sdk.type.ListValue;
import uk.gov.hmcts.ccd.sdk.type.YesOrNo;
import uk.gov.hmcts.reform.divsearch.ccd.model.access.PaymentRequestedReadAccess;
import uk.gov.hmcts.reform.divsearch.ccd.model.access.RequesterProgressReadAccess;
import uk.gov.hmcts.reform.divsearch.ccd.model.access.SuperuserReadAccess;
import uk.gov.hmcts.reform.divsearch.ccd.model.access.SystemUpdateFieldAccess;

@Getter
@Setter
public class PaymentData {
    @CCD(label = "Payment requested", access = PaymentRequestedReadAccess.class)
    private YesOrNo paymentRequested;

    @CCD(
        label = "Payment status",
        access = {SystemUpdateFieldAccess.class, SuperuserReadAccess.class, RequesterProgressReadAccess.class}
    )
    private PaymentStatus paymentStatus;

    @CCD(label = "Payment service request reference", access = SystemUpdateFieldAccess.class)
    private String paymentServiceRequestReference;

    @CCD(label = "Payment reference", access = SystemUpdateFieldAccess.class)
    private String paymentReference;

    @CCD(
        label = "Payment attempts",
        typeOverride = FieldType.Collection,
        typeParameterOverride = "PaymentAttempt",
        access = SystemUpdateFieldAccess.class,
        searchable = false
    )
    private List<ListValue<PaymentAttempt>> paymentAttempts = new ArrayList<>();

    public void setPaymentAttempts(List<ListValue<PaymentAttempt>> paymentAttempts) {
        this.paymentAttempts = paymentAttempts == null ? new ArrayList<>() : new ArrayList<>(paymentAttempts);
    }

    public boolean hasPaymentAttempt(String reference) {
        return findPaymentAttempt(reference).isPresent();
    }

    public void startPaymentAttempt(String reference) {
        LocalDateTime recordedAt = LocalDateTime.now(ZoneOffset.UTC);
        // Older cases can have a current attempt without a collection row.
        if (StringUtils.hasText(paymentReference) && paymentStatus != null && !hasPaymentAttempt(paymentReference)) {
            appendPaymentAttempt(paymentReference, paymentStatus, recordedAt);
        }
        appendPaymentAttempt(reference, PaymentStatus.IN_PROGRESS, recordedAt);
        paymentReference = reference;
        paymentStatus = PaymentStatus.IN_PROGRESS;
    }

    public void recordCurrentPaymentStatus(PaymentStatus status) {
        LocalDateTime recordedAt = LocalDateTime.now(ZoneOffset.UTC);
        findPaymentAttempt(paymentReference).ifPresentOrElse(
            attempt -> attempt.updateStatus(status, recordedAt),
            () -> appendPaymentAttempt(paymentReference, status, recordedAt)
        );
        paymentStatus = status;
    }

    private Optional<PaymentAttempt> findPaymentAttempt(String reference) {
        return paymentAttempts.stream()
            .map(ListValue::getValue)
            .filter(attempt -> reference.equals(attempt.getReference()))
            .findFirst();
    }

    private void appendPaymentAttempt(String reference, PaymentStatus status, LocalDateTime recordedAt) {
        paymentAttempts.add(new ListValue<>(UUID.randomUUID().toString(), new PaymentAttempt(reference, status,
            recordedAt)));
    }
}
