package uk.gov.hmcts.reform.divsearch.web;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition.SUPERUSER_ACCESS_PROFILE;
import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE;

class CitizenAccessTest {
    @Test
    void localPaymentSimulationStillRequiresANonPrivilegedCitizen() {
        assertThat(CitizenAccess.isEligible(List.of("citizen"))).isTrue();
        assertThat(CitizenAccess.isEligible(List.of("caseworker"))).isFalse();
        assertThat(CitizenAccess.isEligible(List.of("citizen", SUPERUSER_ACCESS_PROFILE))).isFalse();
        assertThat(CitizenAccess.isEligible(List.of("citizen", SYSTEM_UPDATE_ACCESS_PROFILE))).isFalse();
    }
}
