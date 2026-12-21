package uk.gov.hmcts.reform.divsearch;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.hmcts.reform.authorisation.ServiceAuthorisationApi;
import uk.gov.hmcts.reform.divsearch.draft.ActiveDraftDiscovery;
import uk.gov.hmcts.reform.divsearch.draft.DraftActions;
import uk.gov.hmcts.reform.divsearch.draft.DraftCreationService;
import uk.gov.hmcts.reform.divsearch.web.RequiresService;
import uk.gov.hmcts.reform.idam.client.IdamApi;
import uk.gov.hmcts.reform.idam.client.models.UserInfo;

import static org.mockito.Mockito.when;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "s2s-authorised.services=ccd_data,divsearch_frontend,dasearch_frontend"
)
@Import(DivSearchHttpTest.ErrorTestController.class)
abstract class DivSearchHttpTest {
    static final String USER_TOKEN = "Bearer user-test-token";
    static final String FRONTEND_TOKEN = "frontend-test-token";
    static final String PRIVATE_ERROR = "private downstream detail";

    @LocalServerPort
    private int port;

    @MockitoBean
    ServiceAuthorisationApi serviceAuth;

    @MockitoBean
    IdamApi idamApi;

    @MockitoBean
    DraftCreationService draftCreationService;

    @MockitoBean
    ActiveDraftDiscovery activeDraftDiscovery;

    @MockitoBean
    DraftActions draftActions;

    final ObjectMapper json = new ObjectMapper();

    void allowFrontendToken() {
        when(serviceAuth.getServiceName("Bearer " + FRONTEND_TOKEN)).thenReturn("divsearch_frontend");
    }

    void allowUserToken() {
        var user = UserInfo.builder().uid("synthetic-caseworker").build();
        when(idamApi.retrieveUserInfo(USER_TOKEN)).thenReturn(user);
    }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestComponent
    @RestController
    static class ErrorTestController {
        @RequiresService(RequiresService.Caller.FRONTEND)
        @GetMapping("/test/unexpected-error")
        void fail() {
            throw new IllegalStateException(PRIVATE_ERROR);
        }

        @GetMapping("/test/unclassified")
        String unclassified() {
            return "unclassified handler ran";
        }
    }
}
