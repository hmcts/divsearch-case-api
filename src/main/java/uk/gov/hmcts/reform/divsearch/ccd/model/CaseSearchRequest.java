package uk.gov.hmcts.reform.divsearch.ccd.model;

import lombok.Getter;
import lombok.Setter;
import uk.gov.hmcts.ccd.sdk.api.CCD;
import uk.gov.hmcts.ccd.sdk.api.ComplexType;

@Getter
@Setter
@ComplexType(name = "CaseSearchRequest", generate = true)
public class CaseSearchRequest {
    @CCD(label = "Search ID")
    private String searchId;

    @CCD(label = "Case reference")
    private String reference;

    public String normalisedReference() {
        return reference == null || reference.length() > 64 ? "" : reference.replaceAll("(?U)[\\s-]", "");
    }

    public boolean hasValidInput() {
        return CaseSearch.isValidSearchId(searchId) && !normalisedReference().isEmpty();
    }
}
