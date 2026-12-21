package uk.gov.hmcts.reform.divsearch.ccd.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import uk.gov.hmcts.ccd.sdk.api.HasLabel;

@Getter
@RequiredArgsConstructor
public enum CaseSearchOutcome implements HasLabel {
    MATCHED("Matched"),
    NO_MATCH("No match"),
    ERROR("Lookup error");

    private final String label;
}
