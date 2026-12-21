package uk.gov.hmcts.reform.divsearch.ccd;

import java.io.File;
import java.util.List;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.ccd.sdk.ResolvedCCDConfig;
import uk.gov.hmcts.ccd.sdk.generator.ConfigGenerator;
import uk.gov.hmcts.ccd.sdk.generator.JsonUtils;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

@Component
class CreatorCaseTypeGrant implements ConfigGenerator<DivSearchCaseData, DivSearchState, DivSearchRole> {
    @Override
    public void write(File outputFolder, ResolvedCCDConfig<DivSearchCaseData, DivSearchState, DivSearchRole> config) {
        // The SDK's case-type authorisation writer skips bracketed case roles.
        var row = JsonUtils.caseRow(config.getCaseType());
        row.put("UserRole", DivSearchRole.CREATOR.getRole());
        row.put("CRUD", DivSearchRole.CREATOR.getCaseTypePermissions());
        JsonUtils.mergeInto(outputFolder.toPath().resolve("AuthorisationCaseType.json"),
            List.of(row), new JsonUtils.AddMissing(), "CaseTypeID", "UserRole");
    }
}
