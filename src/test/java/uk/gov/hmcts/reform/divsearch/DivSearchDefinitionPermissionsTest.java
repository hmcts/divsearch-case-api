package uk.gov.hmcts.reform.divsearch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import uk.gov.hmcts.ccd.sdk.CCDDefinitionGenerator;
import uk.gov.hmcts.ccd.sdk.generator.JSONConfigGenerator;
import uk.gov.hmcts.reform.divsearch.citizen.event.CancelRequest;
import uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentAttempt;
import uk.gov.hmcts.reform.divsearch.systemupdate.event.CreateDraft;
import uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentServiceRequest;
import uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentSuccess;
import uk.gov.hmcts.reform.divsearch.citizen.event.RequestPayment;
import uk.gov.hmcts.reform.divsearch.citizen.event.ConfirmCaseMatch;
import uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentFailure;
import uk.gov.hmcts.reform.divsearch.citizen.event.RecordCaseSearch;
import uk.gov.hmcts.reform.divsearch.systemupdate.event.SendNotification;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchCcdConfiguration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

@SpringBootTest(properties = "idam.s2s-auth.secret=AAAAAAAAAAAAAAAA")
class DivSearchDefinitionPermissionsTest {
    private static final String SUPERUSER = "caseworker-divorce-superuser";
    private static final String SYSTEM_UPDATE = "caseworker-divorce-systemupdate";
    private static final String CREATOR = "[CREATOR]";
    private static final Set<String> PIT_PROBE_FIELDS = Set.of("$$pitCoverageProbes", "$$pitCoverageProbeSize");

    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    private JSONConfigGenerator writer;

    @Autowired
    private CreateDraft citizenCreateRequest;
    @Autowired
    private CancelRequest cancelRequest;
    @Autowired
    private RequestPayment requestPayment;
    @Autowired
    private ConfirmCaseMatch confirmCaseMatch;
    @Autowired
    private RecordCaseSearch recordCaseSearch;
    @Autowired
    private RecordPaymentServiceRequest createServiceRequest;
    @Autowired
    private RecordPaymentAttempt addPayment;
    @Autowired
    private RecordPaymentFailure recordPaymentFailure;
    @Autowired
    private RecordPaymentSuccess paymentMade;
    @Autowired
    private SendNotification sendNotification;

    @TempDir
    private Path output;

    @ParameterizedTest
    @CsvSource({"'', DIV_SEARCH, DA Search", "47, DIV_SEARCH-47, DA Search (DIV_SEARCH-47)"})
    void rendersCaseEventsAndPermissions(String suffix, String caseType, String caseTypeName) throws IOException {
        var config = new DivSearchCcdConfiguration("http://localhost:4013", suffix);
        var generator = new CCDDefinitionGenerator(
            List.of(config, citizenCreateRequest, cancelRequest, recordCaseSearch, confirmCaseMatch, requestPayment,
                createServiceRequest,
                addPayment, recordPaymentFailure, paymentMade, sendNotification),
            writer);
        generator.generateAllCaseTypesToJSON(output.toFile());

        Path definition = output.resolve(caseType);
        assertCaseworkDefinition(definition, caseType, caseTypeName);
        Path caseTypes = definition.resolve("AuthorisationCaseType.json");
        assertGrants(caseTypes, SUPERUSER, "CaseTypeID", tuple(caseType, "R"));
        assertGrants(caseTypes, SYSTEM_UPDATE, "CaseTypeID", tuple(caseType, "CRU"));
        assertGrants(caseTypes, CREATOR, "CaseTypeID", tuple(caseType, "RU"));

        JsonNode caseRoles = mapper.readTree(definition.resolve("CaseRoles.json").toFile());
        assertThat(caseRoles).extracting(row -> row.path("ID").asText()).containsExactly(CREATOR);

        JsonNode mappings = mapper.readTree(definition.resolve("RoleToAccessProfiles.json").toFile());
        assertThat(mappings).extracting(
            row -> row.path("CaseTypeID").asText(), row -> row.path("RoleName").asText(),
            row -> row.path("AccessProfiles").asText(), row -> row.path("ReadOnly").asText(),
            row -> row.path("Disabled").asText(), row -> row.path("CaseAccessCategories").asText())
            .containsExactlyInAnyOrder(
                tuple(caseType, "idam:" + SUPERUSER, SUPERUSER, "N", "N", ""),
                tuple(caseType, "idam:" + SYSTEM_UPDATE, SYSTEM_UPDATE, "N", "N", ""),
                tuple(caseType, CREATOR, CREATOR, "N", "N", ""));

        Path events = definition.resolve("AuthorisationCaseEvent/AuthorisationCaseEvent.json");
        assertThat(mapper.readTree(events.toFile())).extracting(row -> row.path("UserRole").asText())
            .containsOnly(SUPERUSER, SYSTEM_UPDATE, CREATOR);
        assertGrants(events, SUPERUSER, "CaseEventID",
            tuple("create-draft", "R"), tuple("cancel-request", "R"), tuple("confirm-case-match", "R"),
            tuple("record-case-search", "R"),
            tuple("request-payment", "R"), tuple("record-payment-service-request", "R"),
            tuple("record-payment-attempt", "R"), tuple("record-payment-failure", "R"),
            tuple("record-payment-success", "R"), tuple("send-notification", "R"));
        assertGrants(events, SYSTEM_UPDATE, "CaseEventID",
            tuple("create-draft", "CRU"),
            tuple("record-payment-service-request", "CRU"),
            tuple("record-payment-attempt", "CRU"), tuple("record-payment-failure", "CRU"),
            tuple("record-payment-success", "CRU"), tuple("send-notification", "CRU"));
        assertGrants(events, CREATOR, "CaseEventID", tuple("request-payment", "CR"),
            tuple("record-case-search", "CR"), tuple("confirm-case-match", "CR"), tuple("cancel-request", "CR"));

        Path states = definition.resolve("AuthorisationCaseState.json");
        assertGrants(states, SUPERUSER, "CaseStateID",
            tuple("Draft", "R"), tuple("AwaitingPayment", "R"), tuple("Completed", "R"), tuple("Cancelled", "R"));
        assertGrants(states, SYSTEM_UPDATE, "CaseStateID",
            tuple("Draft", "RU"), tuple("AwaitingPayment", "RU"), tuple("Completed", "R"), tuple("Cancelled", "R"));
        assertGrants(states, CREATOR, "CaseStateID", tuple("Draft", "RU"), tuple("AwaitingPayment", "RU"),
            tuple("Cancelled", "R"));

        Path fields = definition.resolve("AuthorisationCaseField");
        assertGrants(fields.resolve(SUPERUSER + ".json"), SUPERUSER, "CaseFieldID",
            tuple("callbackMarker", "R"), tuple("caseHistory", "R"), tuple("paymentStatus", "R"),
            tuple("sourceCase", "R"),
            tuple("copyLinkEmail", "R"));
        assertGrants(fields.resolve(SYSTEM_UPDATE + ".json"), SYSTEM_UPDATE, "CaseFieldID",
            tuple("callbackMarker", "CRU"), tuple("caseHistory", "R"), tuple("paymentStatus", "CRU"),
            tuple("paymentServiceRequestReference", "CRU"), tuple("paymentReference", "CRU"),
            tuple("paymentAttempts", "CRU"), tuple("copyDocument", "CRU"), tuple("sourceCase", "CRU"),
            tuple("copyLinkEmail", "CRU"), tuple("paymentRequested", "R"), tuple("caseSearches", "CRU"),
            tuple("confirmedSearchId", "CRU"), tuple("latestCaseSearch", "CRU"));
        assertGrants(fields.resolve("CREATOR.json"), CREATOR, "CaseFieldID",
            tuple("paymentStatus", "R"), tuple("paymentRequested", "R"), tuple("caseSearchRequest", "CRU"),
            tuple("confirmedSearchId", "CRU"), tuple("sourceCase", "R"), tuple("latestCaseSearch", "R"));

        try (var tabs = Files.list(definition.resolve("CaseTypeTab"))) {
            var progressTabs = tabs.filter(tab -> tab.getFileName().toString().contains("_requestProgress")).toList();
            assertThat(progressTabs).hasSize(2);
            for (Path tab : progressTabs) {
                assertThat(mapper.readTree(tab.toFile()))
                    .extracting(row -> row.path("CaseFieldID").asText())
                    .containsExactlyInAnyOrder("paymentRequested", "paymentStatus");
            }
        }

        Path eventDefinitions = definition.resolve("CaseEvent");
        assertEvent(eventDefinitions, "create-draft", "", "Draft");
        assertEvent(eventDefinitions, "record-case-search", "Draft", "Draft");
        assertEvent(eventDefinitions, "cancel-request", "AwaitingPayment;Draft", "Cancelled");
        assertThat(eventDefinitions.resolve("citizen-confirm-match.json")).doesNotExist();
        assertEvent(eventDefinitions, "confirm-case-match", "Draft", "AwaitingPayment");
        assertEvent(eventDefinitions, "request-payment", "AwaitingPayment", "AwaitingPayment");
        assertEvent(eventDefinitions, "record-payment-service-request", "AwaitingPayment", "AwaitingPayment");
        assertEvent(eventDefinitions, "record-payment-attempt", "AwaitingPayment", "AwaitingPayment");
        assertEvent(eventDefinitions, "record-payment-failure", "AwaitingPayment", "AwaitingPayment");
        assertEvent(eventDefinitions, "record-payment-success", "AwaitingPayment", "AwaitingPayment");
        assertEvent(eventDefinitions, "send-notification", "AwaitingPayment", "Completed");
        assertThat(eventDefinitions.resolve("create-case.json")).doesNotExist();
        assertThat(eventDefinitions.resolve("payment-made.json")).doesNotExist();
        for (String oldEvent : List.of("citizen-create-request", "prepare-payment", "citizen-request-payment",
            "citizen-create-service-request", "citizen-add-payment", "citizen-payment-made", "submit-request")) {
            assertThat(eventDefinitions.resolve(oldEvent + ".json")).doesNotExist();
        }

        JsonNode outcomes = mapper.readTree(definition.resolve("FixedLists/CaseSearchOutcome.json").toFile());
        assertThat(outcomes).extracting(row -> row.path("ListElementCode").asText())
            .containsExactlyInAnyOrder("MATCHED", "NO_MATCH", "ERROR");

        JsonNode statuses = mapper.readTree(definition.resolve("FixedLists/PaymentStatus.json").toFile());
        assertThat(statuses).extracting(row -> row.path("ListElementCode").asText())
            .containsExactlyInAnyOrder("inProgress", "success", "declined", "timedOut", "cancelled", "error");

        JsonNode sources = mapper.readTree(definition.resolve("FixedLists/Source.json").toFile());
        assertThat(sources).extracting(row -> row.path("ListElementCode").asText())
            .containsExactlyInAnyOrder("CCD_DIVORCE", "CCD_NFD", "FAMILYMAN");

        assertThat(fieldTypes(definition.resolve("CaseField.json"), "ID"))
            .contains(tuple("sourceCase", "SourceCase", ""), tuple("copyLinkEmail", "CopyLinkEmail", ""),
                tuple("copyDocument", "Document", ""), tuple("paymentServiceRequestReference", "Text", ""),
                tuple("paymentAttempts", "Collection", "PaymentAttempt"),
                tuple("caseSearches", "Collection", "CaseSearch"), tuple("confirmedSearchId", "Text", ""),
                tuple("caseSearchRequest", "CaseSearchRequest", ""), tuple("latestCaseSearch", "CaseSearch", ""));
        assertThat(mapper.readTree(definition.resolve("CaseField.json").toFile()))
            .extracting(row -> row.path("ID").asText())
            .doesNotContain("sourceCaseReference", "source", "copyDocumentId", "CaseAccessCategory",
                "matchedResultConfirmed");
        try (var complexTypes = Files.list(definition.resolve("ComplexTypes"))) {
            var types = complexTypes.toList();
            assertThat(fieldTypes(sheetWithSuffix(types, "SourceCase"), "ListElementCode"))
                .containsExactlyInAnyOrder(tuple("reference", "Text", ""), tuple("source", "FixedList", "Source"));
            assertThat(fieldTypes(sheetWithSuffix(types, "CopyLinkEmail"), "ListElementCode"))
                .containsExactlyInAnyOrder(tuple("sentTo", "Email", ""), tuple("sentAt", "DateTime", ""));
            assertThat(fieldTypes(sheetWithSuffix(types, "PaymentAttempt"), "ListElementCode"))
                .containsExactlyInAnyOrder(tuple("reference", "Text", ""),
                    tuple("status", "FixedRadioList", "PaymentStatus"), tuple("createdAt", "DateTime", ""),
                    tuple("lastUpdatedAt", "DateTime", ""));
            assertThat(fieldTypes(sheetWithSuffix(types, "CaseSearch"), "ListElementCode"))
                .containsExactlyInAnyOrder(tuple("searchId", "Text", ""),
                    tuple("outcome", "FixedList", "CaseSearchOutcome"), tuple("sourceCase", "SourceCase", ""),
                    tuple("recordedAt", "DateTime", ""), tuple("referenceDigest", "Text", ""));
        }

        Path eventFields = definition.resolve("CaseEventToFields");
        try (var files = Files.walk(definition)) {
            assertThat(files.filter(Files::isRegularFile)
                .filter(
                    file -> file.startsWith(eventFields) || file.equals(definition.resolve("CaseEventToFields.json")))
                .toList())
                .as("DA Search defines no casework UI event field placements")
                .isEmpty();
        }
    }

    private Path sheetWithSuffix(List<Path> sheets, String suffix) {
        return sheets.stream().filter(path -> path.getFileName().toString().endsWith(suffix + ".json"))
            .findFirst().orElseThrow();
    }

    private void assertCaseworkDefinition(Path definition, String caseType, String caseTypeName) throws IOException {
        assertThat(mapper.readTree(definition.resolve("Jurisdiction.json").toFile()))
            .extracting(row -> row.path("ID").asText(), row -> row.path("Name").asText())
            .containsExactly(tuple("DIVORCE", "Family Divorce"));
        assertThat(mapper.readTree(definition.resolve("CaseType.json").toFile()))
            .extracting(row -> row.path("ID").asText(), row -> row.path("Name").asText(),
                row -> row.path("JurisdictionID").asText())
            .containsExactly(tuple(caseType, caseTypeName, "DIVORCE"));
        for (String sheet : List.of("SearchInputFields", "SearchResultFields", "WorkBasketInputFields",
            "WorkBasketResultFields")) {
            assertThat(mapper.readTree(definition.resolve(sheet + ".json").toFile()))
                .extracting(row -> row.path("CaseFieldID").asText(), row -> row.path("UserRole").asText())
                .containsExactlyInAnyOrder(tuple("callbackMarker", SUPERUSER), tuple("callbackMarker", SYSTEM_UPDATE));
        }
        try (var files = Files.list(definition.resolve("CaseTypeTab"))) {
            var tabs = files.toList();
            assertThat(tabs).hasSize(6);
            for (String role : List.of(SUPERUSER, SYSTEM_UPDATE)) {
                var history = mapper.readTree(sheetWithSuffix(tabs, "_CaseHistory" + role).toFile());
                assertThat(history).extracting(row -> row.path("CaseFieldID").asText(),
                    row -> row.path("UserRole").asText()).containsExactly(tuple("caseHistory", role));
            }
        }
    }

    private List<Tuple> fieldTypes(Path sheet, String idColumn) throws IOException {
        JsonNode rows = mapper.readTree(sheet.toFile());
        return rows.valueStream()
            // The CCD SDK reflects over fields injected into the model by PIT during coverage collection.
            .filter(row -> !PIT_PROBE_FIELDS.contains(row.path(idColumn).asText()))
            .map(row -> tuple(row.path(idColumn).asText(), row.path("FieldType").asText(),
                row.path("FieldTypeParameter").asText()))
            .toList();
    }

    private void assertGrants(Path sheet, String role, String idColumn, Tuple... grants) throws IOException {
        JsonNode rows = mapper.readTree(sheet.toFile());
        assertThat(rows).as(sheet.toString())
            .filteredOn(row -> role.equals(row.path("UserRole").asText()))
            .extracting(row -> row.path(idColumn).asText(), row -> row.path("CRUD").asText())
            .containsExactlyInAnyOrder(grants);
    }

    private void assertEvent(Path eventDefinitions, String eventId, String from, String to) throws IOException {
        JsonNode event = mapper.readTree(eventDefinitions.resolve(eventId + ".json").toFile()).get(0);
        assertThat(event.path("PreConditionState(s)").asText()).isEqualTo(from);
        assertThat(event.path("PostConditionState").asText()).isEqualTo(to);
        assertThat(event.path("CallBackURLAboutToSubmitEvent").asText())
            .isEqualTo("http://localhost:4013/callbacks/about-to-submit?eventId=" + eventId);
    }
}
