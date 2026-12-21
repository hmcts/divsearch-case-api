package uk.gov.hmcts.reform.divsearch.ccd.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import uk.gov.hmcts.ccd.sdk.api.HasRole;
import uk.gov.hmcts.ccd.sdk.api.CCD;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;

@Getter
@RequiredArgsConstructor
public enum DivSearchRole implements HasRole {
    SUPERUSER(DivSearchDefinition.SUPERUSER_ACCESS_PROFILE, "R"),
    SYSTEM_UPDATE(DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE, "CRU"),
    @CCD(label = "Requester")
    CREATOR(DivSearchDefinition.CREATOR_ACCESS_PROFILE, "RU");

    private final String role;
    private final String caseTypePermissions;
}
