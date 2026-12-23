package uk.gov.hmcts.reform.divsearch;

import java.net.http.HttpRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import uk.gov.hmcts.ccd.sdk.runtime.CallbackController;
import uk.gov.hmcts.reform.authorisation.exceptions.InvalidTokenException;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CcdCallbackHttpTest extends DivSearchHttpTest {
    private static final String CCD_TOKEN = "ccd-data-test-token";
    private static final String CASE_CALLBACK = """
        {
          "event_id": "%s",
          "case_details": {"jurisdiction": "DIVORCE", "case_type_id": "%s", "state": "Draft", "case_data": {}}
        }
        """;

    @Autowired
    private CallbackController callbackController;

    @Value("${divsearch.case-type-suffix}")
    private String caseTypeSuffix;

    @Test
    void registersSdkCallbackController() {
        assertThat(callbackController).isNotNull();
    }

    @Test
    void routesTheCallbackForCcdDataStore() throws Exception {
        allowUserToken();
        when(serviceAuth.getServiceName("Bearer " + CCD_TOKEN)).thenReturn("ccd_data");

        var response = send(callback().header("Authorization", USER_TOKEN).header("ServiceAuthorization", CCD_TOKEN));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("callback-executed");
    }

    @Test
    void returnsExpectedValidationErrorsInTheCcdCallbackBody() throws Exception {
        allowUserToken();
        when(serviceAuth.getServiceName("Bearer " + CCD_TOKEN)).thenReturn("ccd_data");

        var response = send(callback("confirm-case-match")
            .header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", CCD_TOKEN));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).path("errors"))
            .extracting(error -> error.asText())
            .containsExactly("Confirm the latest successful case search before payment.");
    }

    @Test
    void requiresAServiceTokenEvenWithAValidUserToken() throws Exception {
        allowUserToken();
        assertThat(send(callback().header("Authorization", USER_TOKEN)).statusCode()).isEqualTo(401);
        verifyNoInteractions(serviceAuth);
    }

    @Test
    void requiresAUserTokenEvenWithACcdServiceToken() throws Exception {
        assertThat(send(callback().header("ServiceAuthorization", CCD_TOKEN)).statusCode()).isEqualTo(401);
        verifyNoInteractions(serviceAuth, idamApi);
    }

    @Test
    void rejectsTheFrontendServiceOnCcdCallbacks() throws Exception {
        allowUserToken();
        allowFrontendToken();

        var response = send(callback().header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", "Bearer " + FRONTEND_TOKEN));
        assertThat(response.statusCode()).isEqualTo(403);
    }

    @Test
    void rejectsInvalidServiceTokens() throws Exception {
        allowUserToken();
        when(serviceAuth.getServiceName("Bearer invalid-test-token"))
            .thenThrow(new InvalidTokenException("Invalid service token", null));

        var response = send(callback().header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", "Bearer invalid-test-token"));
        assertThat(response.statusCode()).isEqualTo(401);
    }

    private HttpRequest.Builder callback() {
        return callback("create-draft");
    }

    private HttpRequest.Builder callback(String eventId) {
        return request("/callbacks/about-to-submit?eventId=" + eventId)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(
                CASE_CALLBACK.formatted(eventId, DivSearchDefinition.caseTypeId(caseTypeSuffix))));
    }
}
