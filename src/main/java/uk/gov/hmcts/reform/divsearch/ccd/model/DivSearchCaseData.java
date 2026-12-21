package uk.gov.hmcts.reform.divsearch.ccd.model;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.Getter;
import lombok.Setter;
import uk.gov.hmcts.ccd.sdk.api.CCD;
import uk.gov.hmcts.ccd.sdk.type.Document;
import uk.gov.hmcts.ccd.sdk.type.FieldType;
import uk.gov.hmcts.ccd.sdk.type.ListValue;
import uk.gov.hmcts.reform.divsearch.ccd.model.access.CopyLinkEmailAccess;
import uk.gov.hmcts.reform.divsearch.ccd.model.access.CreatorEventFieldAccess;
import uk.gov.hmcts.reform.divsearch.ccd.model.access.RequesterProgressReadAccess;
import uk.gov.hmcts.reform.divsearch.ccd.model.access.SuperuserReadAccess;
import uk.gov.hmcts.reform.divsearch.ccd.model.access.SystemUpdateFieldAccess;

@Getter
@Setter
public class DivSearchCaseData {
    @CCD(label = "Callback marker", access = {SystemUpdateFieldAccess.class, SuperuserReadAccess.class})
    private String callbackMarker;

    @CCD(
        label = "Source case",
        access = {SystemUpdateFieldAccess.class, SuperuserReadAccess.class,
            RequesterProgressReadAccess.class}
    )
    private SourceCase sourceCase;

    @CCD(
        label = "Case searches",
        typeOverride = FieldType.Collection,
        typeParameterOverride = "CaseSearch",
        access = SystemUpdateFieldAccess.class,
        searchable = false
    )
    private List<ListValue<CaseSearch>> caseSearches = new ArrayList<>();

    @CCD(label = "Case search request", access = CreatorEventFieldAccess.class, searchable = false)
    private CaseSearchRequest caseSearchRequest;

    @CCD(
        label = "Latest case search",
        access = {SystemUpdateFieldAccess.class, RequesterProgressReadAccess.class},
        searchable = false
    )
    private CaseSearch latestCaseSearch;

    @CCD(
        label = "Confirmed search ID",
        access = {SystemUpdateFieldAccess.class, CreatorEventFieldAccess.class},
        searchable = false
    )
    private String confirmedSearchId;

    @JsonUnwrapped
    private PaymentData payment = new PaymentData();

    @CCD(label = "Copy document", access = SystemUpdateFieldAccess.class)
    private Document copyDocument;

    @CCD(label = "Copy link email", access = CopyLinkEmailAccess.class)
    private CopyLinkEmail copyLinkEmail;

    public void setCaseSearches(List<ListValue<CaseSearch>> caseSearches) {
        this.caseSearches = caseSearches == null ? new ArrayList<>() : new ArrayList<>(caseSearches);
    }

    public CaseSearch latestSearch() {
        return caseSearches.isEmpty() ? null : caseSearches.getLast().getValue();
    }

    public Optional<CaseSearch> findSearch(String searchId) {
        return caseSearches.stream().map(ListValue::getValue)
            .filter(search -> searchId.equals(search.getSearchId())).findFirst();
    }

    public void recordSearch(CaseSearch observation) {
        var search = new CaseSearch(observation.getSearchId(), observation.getOutcome(), observation.getSourceCase());
        search.setRecordedAt(LocalDateTime.now(ZoneOffset.UTC));
        search.setReferenceDigest(observation.getReferenceDigest());
        caseSearches.add(new ListValue<>(search.getSearchId(), search));
        latestCaseSearch = new CaseSearch(search.getSearchId(), search.getOutcome(), search.getSourceCase());
    }
}
