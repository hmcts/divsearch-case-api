package uk.gov.hmcts.reform.divsearch.idam;

import feign.FeignException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import uk.gov.hmcts.reform.idam.client.IdamClient;
import uk.gov.hmcts.reform.idam.client.OAuth2Configuration;
import uk.gov.hmcts.reform.idam.client.models.TokenResponse;
import uk.gov.hmcts.reform.idam.client.models.UserInfo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IdamServiceTest {
    private static final Instant ISSUED_AT = Instant.parse("2026-01-01T10:00:00Z");
    private static final String USERNAME = "system-update@example.com";
    private static final String PASSWORD = "test-password";
    private static final UserInfo USER = UserInfo.builder().uid("system-update-user-id").build();

    private final IdamClient idam = mock(IdamClient.class);
    private final Clock clock = mock(Clock.class);
    private final IdamService idamService = new IdamService(idam,
        new OAuth2Configuration("", "test-client", "test-client-secret", "openid profile roles"),
        USERNAME, PASSWORD, clock);

    @BeforeEach
    void prepareUserInfo() {
        when(clock.instant()).thenReturn(ISSUED_AT);
        when(idam.getUserInfo("Bearer first-token")).thenReturn(USER);
        when(idam.getUserInfo("Bearer refreshed-token")).thenReturn(USER);
    }

    @Test
    void refreshesTwoHoursAfterCachingTheTokenAndChecksUserInfoOnEachRequest() {
        Instant writtenAt = ISSUED_AT.plusSeconds(2);
        when(idam.getAccessTokenResponse(USERNAME, PASSWORD))
            .thenAnswer(invocation -> {
                when(clock.instant()).thenReturn(writtenAt);
                return tokenResponse("first-token", "300");
            })
            .thenReturn(tokenResponse("refreshed-token", "300"));
        Instant expiry = writtenAt.plus(Duration.ofHours(2));

        assertThat(idamService.retrieveSystemUpdateUserDetails().bearerToken()).isEqualTo("Bearer first-token");
        when(clock.instant()).thenReturn(expiry.minusSeconds(1));
        assertThat(idamService.retrieveSystemUpdateUserDetails().bearerToken()).isEqualTo("Bearer first-token");
        verify(idam).getAccessTokenResponse(USERNAME, PASSWORD);
        verify(idam, times(2)).getUserInfo("Bearer first-token");

        when(clock.instant()).thenReturn(expiry);
        assertThat(idamService.retrieveSystemUpdateUserDetails().bearerToken()).isEqualTo("Bearer refreshed-token");
        verify(idam, times(2)).getAccessTokenResponse(USERNAME, PASSWORD);
        verify(idam).getUserInfo("Bearer refreshed-token");
    }

    @Test
    void invalidatesARejectedTokenWithoutRetryingTheCurrentRequest() {
        when(idam.getAccessTokenResponse(USERNAME, PASSWORD))
            .thenReturn(tokenResponse("first-token", "300"), tokenResponse("refreshed-token", "300"));
        var rejected = mock(FeignException.Unauthorized.class);
        when(idam.getUserInfo("Bearer first-token")).thenReturn(USER).thenThrow(rejected);

        idamService.retrieveSystemUpdateUserDetails();
        assertThatExceptionOfType(IdamService.SystemUpdateAuthenticationException.class)
            .isThrownBy(idamService::retrieveSystemUpdateUserDetails)
            .withCause(rejected);
        verify(idam).getAccessTokenResponse(USERNAME, PASSWORD);

        assertThat(idamService.retrieveSystemUpdateUserDetails().bearerToken()).isEqualTo("Bearer refreshed-token");
        verify(idam, times(2)).getAccessTokenResponse(USERNAME, PASSWORD);
    }

    @ParameterizedTest
    @CsvSource(
        {
            "'', test-password, test-client, test-client-secret",
            "system-update@example.com, '', test-client, test-client-secret",
            "system-update@example.com, test-password, '', test-client-secret",
            "system-update@example.com, test-password, test-client, ''"
        }
    )
    void reportsAuthenticationFailureWhenASystemUpdateCredentialIsMissing(
        String username, String password, String clientId, String clientSecret
    ) {
        var unconfigured = new IdamService(idam,
            new OAuth2Configuration("", clientId, clientSecret, "openid profile roles"),
            username, password, clock);

        assertThatExceptionOfType(IdamService.SystemUpdateAuthenticationException.class)
            .isThrownBy(unconfigured::retrieveSystemUpdateUserDetails)
            .withMessage("System-update IDAM authentication failed");

        verifyNoInteractions(idam);
    }

    private TokenResponse tokenResponse(String accessToken, String expiresIn) {
        return new TokenResponse(accessToken, expiresIn, "", "", "", "Bearer");
    }
}
