package uk.gov.hmcts.reform.divsearch.ccd;

import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.ccd.sdk.api.CCDConfig;
import uk.gov.hmcts.ccd.sdk.api.ConfigBuilder;
import uk.gov.hmcts.ccd.sdk.api.Permission;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

@Component
public class DivSearchCcdConfiguration implements CCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> {
    public static final String JURISDICTION = "DIVORCE";

    private final String callbackUrl;
    private final String caseType;

    public DivSearchCcdConfiguration(
        @Value("${divsearch.callback-url}") String callbackUrl,
        @Value("${divsearch.case-type-suffix}") String caseTypeSuffix
    ) {
        this.callbackUrl = callbackUrl;
        caseType = DivSearchDefinition.caseTypeId(caseTypeSuffix);
    }

    @Override
    public void configure(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        configureCaseType(builder);
        configureAccess(builder);
        configureTabs(builder);
        configureSearchLayouts(builder);
    }

    private void configureCaseType(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.jurisdiction(JURISDICTION, "Family Divorce", "Family Divorce: dissolution of marriage");
        String name = caseType.equals(DivSearchDefinition.CASE_TYPE)
            ? "DA Search"
            : "DA Search (" + caseType + ")";
        builder.caseType(caseType, name, "DA Search cases");
        builder.setCallbackHost(callbackUrl);
    }

    private void configureAccess(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        builder.caseRoleToAccessProfile(DivSearchRole.SUPERUSER).legacyIdamRole();
        builder.caseRoleToAccessProfile(DivSearchRole.SYSTEM_UPDATE).legacyIdamRole();
        builder.caseRoleToAccessProfile(DivSearchRole.CREATOR)
            .accessProfiles(DivSearchRole.CREATOR.getRole())
            .build();
        builder.explicitStateGrants();
        for (DivSearchState state : DivSearchState.values()) {
            builder.grant(state, Set.of(Permission.R), DivSearchRole.SUPERUSER);
        }
        builder.grant(DivSearchState.Draft, Set.of(Permission.R, Permission.U),
            DivSearchRole.SYSTEM_UPDATE, DivSearchRole.CREATOR);
        builder.grant(DivSearchState.AwaitingPayment, Set.of(Permission.R, Permission.U),
            DivSearchRole.SYSTEM_UPDATE, DivSearchRole.CREATOR);
        builder.grant(DivSearchState.Completed, Set.of(Permission.R), DivSearchRole.SYSTEM_UPDATE);
        builder.grant(DivSearchState.Cancelled, Set.of(Permission.R), DivSearchRole.SYSTEM_UPDATE);
        builder.grant(DivSearchState.Cancelled, Set.of(Permission.R), DivSearchRole.CREATOR);
    }

    private void configureTabs(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        // CaseHistoryFieldGrant supplies read access to the SDK's history field for the tab below.
        builder.omitHistoryForRoles(DivSearchRole.SUPERUSER, DivSearchRole.SYSTEM_UPDATE, DivSearchRole.CREATOR);
        builder.tab("CaseHistory", "History")
            .forRoles(DivSearchRole.SUPERUSER, DivSearchRole.SYSTEM_UPDATE)
            .field("caseHistory");

        builder.tab("caseDetails", "Case details")
            .forRoles(DivSearchRole.SUPERUSER, DivSearchRole.SYSTEM_UPDATE)
            .field(DivSearchCaseData::getCallbackMarker)
            .field(DivSearchCaseData::getSourceCase)
            .field(DivSearchCaseData::getCopyLinkEmail)
            .field("paymentStatus");
        builder.tab("requestProgress", "Request progress")
            .forRoles(DivSearchRole.CREATOR, DivSearchRole.SYSTEM_UPDATE)
            .field("paymentRequested")
            .field("paymentStatus");
    }

    private void configureSearchLayouts(ConfigBuilder<DivSearchCaseData, DivSearchState, DivSearchRole> builder) {
        for (DivSearchRole role : List.of(DivSearchRole.SUPERUSER, DivSearchRole.SYSTEM_UPDATE)) {
            builder.searchInputFields().field(DivSearchCaseData::getCallbackMarker, "Callback marker", role);
            builder.searchResultFields().field(DivSearchCaseData::getCallbackMarker, "Callback marker", role);
            builder.workBasketInputFields().field(DivSearchCaseData::getCallbackMarker, "Callback marker", role);
            builder.workBasketResultFields().field(DivSearchCaseData::getCallbackMarker, "Callback marker", role);
        }
    }
}
