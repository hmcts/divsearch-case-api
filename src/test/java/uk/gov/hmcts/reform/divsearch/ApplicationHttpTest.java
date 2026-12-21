package uk.gov.hmcts.reform.divsearch;

import feign.FeignException;
import feign.codec.Decoder;
import feign.jackson.JacksonDecoder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.openfeign.FeignClientFactory;
import org.springframework.context.ApplicationContext;
import uk.gov.hmcts.reform.ccd.client.CaseAccessApi;
import uk.gov.hmcts.reform.ccd.client.CoreCaseDataApi;
import uk.gov.hmcts.reform.divsearch.ccd.CcdApi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ApplicationHttpTest extends DivSearchHttpTest {
    @Test
    void registersOneCoreCcdClientWithItsOwnDecoderAndASeparateCaseAccessClient(@Autowired ApplicationContext context) {
        assertThat(context.getBeansOfType(CoreCaseDataApi.class).values()).singleElement().isInstanceOf(CcdApi.class);
        assertThat(context.getBeansOfType(CaseAccessApi.class).values()).hasSize(1);
        assertThat(context.getBean(FeignClientFactory.class).getInstance("divsearch-ccd", Decoder.class))
            .isInstanceOf(JacksonDecoder.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/health", "/health/liveness", "/health/readiness", "/prometheus"})
    void monitoringIsAvailableWithoutAuthentication(String path) throws Exception {
        assertThat(send(request(path).GET()).statusCode()).isEqualTo(200);
        verifyNoInteractions(idamApi, serviceAuth);
    }

    @Test
    void requiresAUserTokenOnActuatorInfo() throws Exception {
        assertThat(send(request("/info").GET()).statusCode()).isEqualTo(401);
        verifyNoInteractions(idamApi, serviceAuth);
    }

    @Test
    void validUserTokenAloneCannotReachActuatorInfo() throws Exception {
        allowUserToken();
        assertThat(send(request("/info").header("Authorization", USER_TOKEN).GET()).statusCode()).isEqualTo(401);
        verifyNoInteractions(draftCreationService, activeDraftDiscovery, draftActions, serviceAuth);
    }

    @Test
    void requiresBothTokensOnActuatorInfo() throws Exception {
        allowUserToken();
        allowFrontendToken();
        assertThat(send(request("/info").header("ServiceAuthorization", FRONTEND_TOKEN).GET()).statusCode())
            .isEqualTo(401);
        assertThat(send(request("/info").header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", FRONTEND_TOKEN).GET()).statusCode()).isEqualTo(200);
    }

    @Test
    void rejectsAnIdamTokenThatFailedValidation() throws Exception {
        allowFrontendToken();
        when(idamApi.retrieveUserInfo(USER_TOKEN)).thenThrow(mock(FeignException.Unauthorized.class));
        assertThat(send(request("/info").header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", FRONTEND_TOKEN).GET()).statusCode()).isEqualTo(401);
    }

    @Test
    void returnsServiceUnavailableWhenIdamCannotValidateTheToken() throws Exception {
        allowFrontendToken();
        when(idamApi.retrieveUserInfo(USER_TOKEN)).thenThrow(mock(FeignException.ServiceUnavailable.class));
        assertThat(send(request("/info").header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", FRONTEND_TOKEN).GET()).statusCode()).isEqualTo(503);
    }

    @ParameterizedTest
    @ValueSource(strings = {"divsearch_frontend", "ccd_data"})
    void deniesUnclassifiedApplicationHandlersEvenWithValidCredentials(String service) throws Exception {
        allowUserToken();
        when(serviceAuth.getServiceName("Bearer " + FRONTEND_TOKEN)).thenReturn(service);

        var response = send(request("/test/unclassified").header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", FRONTEND_TOKEN).GET());

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).doesNotContain("unclassified handler ran");
    }

    @Test
    void returnsSafeProblemDetailsForUnexpectedFailuresInAnotherController() throws Exception {
        allowUserToken();

        allowFrontendToken();
        var response = send(request("/test/unexpected-error").header("Authorization", USER_TOKEN)
            .header("ServiceAuthorization", FRONTEND_TOKEN).GET());

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(json.readTree(response.body()).path("detail").asText()).isEqualTo("An unexpected error occurred");
        assertThat(response.body()).doesNotContain(PRIVATE_ERROR);
    }
}
