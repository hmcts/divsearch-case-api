package uk.gov.hmcts.reform.divsearch.ccd.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import uk.gov.hmcts.ccd.sdk.api.CCD;
import uk.gov.hmcts.ccd.sdk.api.ComplexType;
import uk.gov.hmcts.ccd.sdk.type.FieldType;

@Getter
@Setter
@NoArgsConstructor
@ComplexType(name = "CaseSearch", generate = true)
public class CaseSearch {
    @CCD(label = "Search ID")
    private String searchId;

    @CCD(label = "Search outcome", typeOverride = FieldType.FixedList, typeParameterOverride = "CaseSearchOutcome")
    private CaseSearchOutcome outcome;

    @CCD(label = "Matched source case")
    @Setter(AccessLevel.NONE)
    private SourceCase sourceCase;

    @CCD(label = "Recorded at")
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private LocalDateTime recordedAt;

    @CCD(label = "Search reference digest")
    private String referenceDigest;

    public CaseSearch(String searchId, CaseSearchOutcome outcome, SourceCase sourceCase) {
        this.searchId = searchId;
        this.outcome = outcome;
        this.sourceCase = sourceCase;
    }

    public static boolean isValidSearchId(String searchId) {
        return searchId != null && searchId.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }

    public boolean hasValidOutcome() {
        return switch (outcome) {
            case MATCHED -> sourceCase != null && sourceCase.hasReferenceAndSource();
            case NO_MATCH, ERROR -> sourceCase == null;
            case null -> false;
        };
    }

    public void setSourceCase(SourceCase sourceCase) {
        // CCD can supply an empty complex object for an unset source.
        this.sourceCase = sourceCase != null && sourceCase.getReference() == null && sourceCase.getSource() == null
            ? null
            : sourceCase;
    }
}
