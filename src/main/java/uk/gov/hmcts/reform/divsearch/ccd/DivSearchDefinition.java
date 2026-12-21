package uk.gov.hmcts.reform.divsearch.ccd;

public final class DivSearchDefinition {
    public static final String CASE_TYPE = "DIV_SEARCH";
    public static final String SUPERUSER_ACCESS_PROFILE = "caseworker-divorce-superuser";
    public static final String SYSTEM_UPDATE_ACCESS_PROFILE = "caseworker-divorce-systemupdate";
    public static final String CREATOR_ACCESS_PROFILE = "[CREATOR]";

    private DivSearchDefinition() {
    }

    public static String caseTypeId(String suffix) {
        if (suffix == null || suffix.isEmpty()) {
            return CASE_TYPE;
        }
        if (!suffix.matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("DIVSEARCH_CASE_TYPE_SUFFIX must be a positive numeric PR ID");
        }
        return CASE_TYPE + "-" + suffix;
    }
}
