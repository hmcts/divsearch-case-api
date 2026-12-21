package uk.gov.hmcts.reform.divsearch;

import java.io.File;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;
import uk.gov.hmcts.ccd.sdk.CCDDefinitionGenerator;
import uk.gov.hmcts.rse.ccd.lib.api.CFTLib;
import uk.gov.hmcts.rse.ccd.lib.api.CFTLibConfigurer;
import uk.gov.hmcts.rse.ccd.lib.api.IdamUser;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;

import static uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration.JURISDICTION;

@Component
public class LocalCcdConfiguration implements CFTLibConfigurer {
    static final String SUPERUSER_EMAIL = "divsearch-caseworker@example.com";
    static final String SYSTEM_UPDATE_EMAIL = "divsearch-workflow@example.com";
    static final String REQUESTER_EMAIL = "divsearch-requester@example.com";
    static final String OTHER_REQUESTER_EMAIL = "divsearch-other-requester@example.com";
    static final String CITIZEN_EMAIL = "divsearch-citizen@example.com";
    static final String OTHER_CITIZEN_EMAIL = "divsearch-other-citizen@example.com";

    private final CCDDefinitionGenerator generator;
    private final File definitions;
    private final String caseType;

    public LocalCcdConfiguration(
        @Lazy CCDDefinitionGenerator generator,
        @Value("${DIVSEARCH_CFTLIB_DEFINITIONS}") File definitions,
        @Value("${divsearch.case-type-suffix}") String caseTypeSuffix
    ) {
        this.generator = generator;
        this.definitions = definitions;
        caseType = DivSearchDefinition.caseTypeId(caseTypeSuffix);
    }

    @Override
    public void configure(CFTLib lib) throws Exception {
        lib.createRoles(DivSearchRole.SUPERUSER.getRole(), DivSearchRole.SYSTEM_UPDATE.getRole());
        File caseDefinition = new File(definitions, caseType);
        FileSystemUtils.deleteRecursively(caseDefinition.toPath());
        generator.generateAllCaseTypesToJSON(definitions);
        lib.importJsonDefinition(caseDefinition);

        String superuser = DivSearchRole.SUPERUSER.getRole();
        String systemUpdateRole = DivSearchRole.SYSTEM_UPDATE.getRole();
        configureUser(lib, SUPERUSER_EMAIL, superuser, "caseworker", superuser);
        configureUser(lib, SYSTEM_UPDATE_EMAIL, systemUpdateRole, "caseworker", "caseworker-divorce", systemUpdateRole);
        lib.createIdamUser(IdamUser.quickLogin("DA Search requester", "A", "Requester", REQUESTER_EMAIL,
            "caseworker"));
        lib.createIdamUser(IdamUser.quickLogin("Other DA Search requester", "Another", "Requester",
            OTHER_REQUESTER_EMAIL, "caseworker"));
        lib.createIdamUser(IdamUser.quickLogin("DA Search citizen", "A", "Citizen", CITIZEN_EMAIL, "citizen"));
        lib.createIdamUser(
            IdamUser.quickLogin("DA Search citizen", "Another", "Citizen", OTHER_CITIZEN_EMAIL, "citizen"));
    }

    private void configureUser(CFTLib lib, String email, String role, String... idamRoles) throws Exception {
        String userId = lib.createIdamUser(IdamUser.quickLogin(
            "DA Search", "DA Search", "Caseworker", email, idamRoles
        ));
        lib.createProfile(email, JURISDICTION, caseType, DivSearchState.Draft.name());
        lib.configureRoleAssignments("""
            [{
              "email": "%s",
              "id": "%s",
              "replaceOrganisationRoles": true,
              "roleAssignments": [{
                "roleType": "ORGANISATION",
                "roleName": "%s",
                "grantType": "STANDARD",
                "roleCategory": "ADMIN",
                "classification": "PUBLIC",
                "readOnly": false,
                "attributes": {"jurisdiction": "%s", "caseType": "%s"}
              }]
            }]
            """.formatted(email, userId, role, JURISDICTION, caseType));
    }
}
