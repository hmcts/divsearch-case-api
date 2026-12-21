package uk.gov.hmcts.reform.divsearch.ccd;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import uk.gov.hmcts.befta.dse.ccd.CcdEnvironment;
import uk.gov.hmcts.befta.dse.ccd.CcdRoleConfig;
import uk.gov.hmcts.befta.dse.ccd.DataLoaderToDefinitionStore;

public class HighLevelDataSetupApp extends DataLoaderToDefinitionStore {
    public HighLevelDataSetupApp(CcdEnvironment environment) {
        super(environment);
    }

    public static void main(String[] args) throws IOException {
        var environment = System.getenv();
        var request = importRequest(args, environment);
        if (!Files.isRegularFile(request.workbook())) {
            throw new IllegalStateException("Generated CCD workbook is missing: " + request.workbook());
        }
        for (var setting : List.of("DEFINITION_STORE_URL_BASE", "IDAM_API_URL_BASE", "S2S_URL_BASE",
            "DEFINITION_IMPORTER_USERNAME", "DEFINITION_IMPORTER_PASSWORD", "CCD_API_GATEWAY_S2S_ID",
            "CCD_API_GATEWAY_S2S_KEY", "CCD_API_GATEWAY_OAUTH2_CLIENT_ID", "CCD_API_GATEWAY_OAUTH2_CLIENT_SECRET",
            "CCD_API_GATEWAY_OAUTH2_REDIRECT_URL")) {
            requiredSetting(environment, setting);
        }
        var importer = new HighLevelDataSetupApp(request.target());
        importer.addCcdRoles();
        importer.importWorkbook(request.workbook());
    }

    static ImportRequest importRequest(String[] args, Map<String, String> environment) {
        if (args.length != 1 || !args[0].equals(requiredSetting(environment, "DIVSEARCH_IMPORT_ENVIRONMENT"))) {
            throw new IllegalArgumentException("CNP import target must match DIVSEARCH_IMPORT_ENVIRONMENT");
        }
        var target = CcdEnvironment.valueOf(args[0].toUpperCase(Locale.ROOT));
        var caseType = DivSearchDefinition.caseTypeId(environment.get("DIVSEARCH_CASE_TYPE_SUFFIX"));
        boolean hasSuffix = !caseType.equals(DivSearchDefinition.CASE_TYPE);
        if ((target == CcdEnvironment.PREVIEW) != hasSuffix) {
            throw new IllegalArgumentException("Only PR preview imports require a case type suffix");
        }
        var callbackUrl = URI.create(requiredSetting(environment, "DIVSEARCH_CALLBACK_URL"));
        if (callbackUrl.getHost() == null || !List.of("http", "https").contains(callbackUrl.getScheme())) {
            throw new IllegalArgumentException("DIVSEARCH_CALLBACK_URL must be an absolute HTTP(S) URL");
        }
        var definition = Path.of(requiredSetting(environment, "DIVSEARCH_CCD_OUTPUT"),
            "ccd-%s-%s.xlsx".formatted(caseType, args[0]));
        return new ImportRequest(target, definition);
    }

    record ImportRequest(CcdEnvironment target, Path workbook) {
    }

    @Override
    public void addCcdRoles() {
        addCcdRole(new CcdRoleConfig(DivSearchDefinition.SUPERUSER_ACCESS_PROFILE, "PUBLIC"));
        addCcdRole(new CcdRoleConfig(DivSearchDefinition.SYSTEM_UPDATE_ACCESS_PROFILE, "PUBLIC"));
    }

    private void importWorkbook(Path workbook) throws IOException {
        // BEFTA deletes its input after import. Keep the original workbook for Jenkins to archive.
        var temporaryDirectory = Files.createTempDirectory("divsearch-ccd-import-");
        var upload = temporaryDirectory.resolve(workbook.getFileName());
        try {
            Files.copy(workbook, upload);
            importDefinition(upload.toString());
        } finally {
            Files.deleteIfExists(upload);
            Files.deleteIfExists(temporaryDirectory);
        }
    }

    private static String requiredSetting(Map<String, String> environment, String name) {
        var value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required for CCD definition import");
        }
        return value;
    }
}
