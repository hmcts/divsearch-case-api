package uk.gov.hmcts.reform.divsearch.ccd.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import uk.gov.hmcts.ccd.sdk.api.HasLabel;

@Getter
@RequiredArgsConstructor
public enum Source implements HasLabel {
    CCD_DIVORCE("CCD Divorce"),
    CCD_NFD("CCD NFD"),
    FAMILYMAN("FamilyMan");

    private final String label;
}
