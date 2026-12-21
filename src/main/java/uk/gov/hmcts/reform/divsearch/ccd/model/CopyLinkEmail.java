package uk.gov.hmcts.reform.divsearch.ccd.model;

import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;
import uk.gov.hmcts.ccd.sdk.api.CCD;
import uk.gov.hmcts.ccd.sdk.api.ComplexType;
import uk.gov.hmcts.ccd.sdk.type.FieldType;

@Getter
@Setter
@ComplexType(name = "CopyLinkEmail", generate = true)
public class CopyLinkEmail {
    @CCD(label = "Sent to", typeOverride = FieldType.Email)
    private String sentTo;

    @CCD(label = "Sent at")
    private LocalDateTime sentAt;
}
