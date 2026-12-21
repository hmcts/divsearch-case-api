package uk.gov.hmcts.reform.divsearch.ccd;

import java.io.File;
import java.util.List;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.ccd.sdk.ResolvedCCDConfig;
import uk.gov.hmcts.ccd.sdk.api.Permission;
import uk.gov.hmcts.ccd.sdk.generator.ConfigGenerator;
import uk.gov.hmcts.ccd.sdk.generator.GeneratorUtils;
import uk.gov.hmcts.ccd.sdk.generator.JsonUtils;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

@Component
class CaseHistoryFieldGrant implements ConfigGenerator<DivSearchCaseData, DivSearchState, DivSearchRole> {
    @Override
    public void write(File outputFolder, ResolvedCCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> config) {
        // With no event field placements, the SDK does not derive tab grants for its synthetic history field.
        var grants = GeneratorUtils.ensureDirectory(outputFolder, "AuthorisationCaseField").toPath();
        for (var role : List.of(DivSearchRole.SUPERUSER, DivSearchRole.SYSTEM_UPDATE)) {
            var row = JsonUtils.caseRow(config.getCaseType());
            row.put("UserRole", role.getRole());
            row.put("CaseFieldID", "caseHistory");
            row.put("CRUD", Permission.R.name());
            JsonUtils.mergeInto(grants.resolve(role.getRole() + ".json"), List.of(row), new JsonUtils.AddMissing(),
                "CaseFieldID", "UserRole");
        }
    }
}
