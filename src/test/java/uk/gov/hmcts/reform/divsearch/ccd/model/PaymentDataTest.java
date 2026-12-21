package uk.gov.hmcts.reform.divsearch.ccd.model;

import org.junit.jupiter.api.Test;
import uk.gov.hmcts.ccd.sdk.type.ListValue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

class PaymentDataTest {
    @Test
    void preservesThePreviouslyRecordedAttemptWhenAnOlderCaseRetries() {
        var data = new PaymentData();
        data.setPaymentReference("RC-FIRST");
        data.setPaymentStatus(PaymentStatus.DECLINED);
        data.setPaymentAttempts(null);

        data.startPaymentAttempt("RC-SECOND");

        assertThat(data.getPaymentAttempts()).extracting(ListValue::getValue)
            .extracting(PaymentAttempt::getReference, PaymentAttempt::getStatus)
            .containsExactly(tuple("RC-FIRST", PaymentStatus.DECLINED), tuple("RC-SECOND", PaymentStatus.IN_PROGRESS));
        assertThat(data.getPaymentReference()).isEqualTo("RC-SECOND");
        assertThat(data.getPaymentStatus()).isEqualTo(PaymentStatus.IN_PROGRESS);
    }
}
