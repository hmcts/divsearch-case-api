package uk.gov.hmcts.reform.divsearch.web;

import java.util.List;

import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition.SUPERUSER_ACCESS_PROFILE;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE;

final class CitizenAccess {
    private CitizenAccess() {
    }

    static boolean isEligible(List<String> roles) {
        return roles.contains("citizen") && !hasPrivilegedRole(roles);
    }

    static boolean hasPrivilegedRole(List<String> roles) {
        return roles.contains(SUPERUSER_ACCESS_PROFILE) || roles.contains(SYSTEM_UPDATE_ACCESS_PROFILE);
    }
}
