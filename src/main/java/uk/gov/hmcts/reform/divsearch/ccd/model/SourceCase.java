package uk.gov.hmcts.reform.divsearch.ccd.model;

import lombok.Getter;
import lombok.Setter;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.ccd.sdk.api.CCD;
import uk.gov.hmcts.ccd.sdk.api.ComplexType;
import uk.gov.hmcts.ccd.sdk.type.FieldType;

@Getter
@Setter
@ComplexType(name = "SourceCase", generate = true)
public class SourceCase {
    @CCD(label = "Source case reference")
    private String reference;

    @CCD(label = "Source", typeOverride = FieldType.FixedList, typeParameterOverride = "Source")
    private Source source;

    public boolean hasReferenceAndSource() {
        return StringUtils.hasText(reference) && source != null;
    }
}
