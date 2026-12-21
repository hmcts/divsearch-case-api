package uk.gov.hmcts.reform.divsearch.config;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import uk.gov.hmcts.reform.authorisation.ServiceAuthorisationApi;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthConfigurationTest {
    private final ServiceAuthorisationApi serviceAuth = mock(ServiceAuthorisationApi.class);
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withUserConfiguration(AuthConfiguration.class)
        .withBean(ServiceAuthorisationApi.class, () -> serviceAuth)
        .withPropertyValues("idam.s2s-auth.microservice=divsearch_case_api");

    @Test
    void sharesOneGeneratorAndUsesTheFiveMinuteRefreshWindow() {
        String expiring = tokenWithLifetime(Duration.ofMinutes(4));
        String fresh = tokenWithLifetime(Duration.ofMinutes(30));
        when(serviceAuth.serviceToken(anyMap())).thenReturn(expiring, fresh);

        contextRunner.withPropertyValues("idam.s2s-auth.secret=AAAAAAAAAAAAAAAA").run(context -> {
            assertThat(context).hasSingleBean(AuthTokenGenerator.class);
            var generator = context.getBean(AuthTokenGenerator.class);

            assertThat(generator.generate()).isEqualTo("Bearer " + expiring);
            assertThat(generator.generate()).isEqualTo("Bearer " + fresh);
            assertThat(context.getBean(AuthTokenGenerator.class).generate()).isEqualTo("Bearer " + fresh);
            verify(serviceAuth, times(2)).serviceToken(anyMap());
        });
    }

    @Test
    void failsToStartWhenTheOutboundSecretIsBlank() {
        contextRunner.withPropertyValues("idam.s2s-auth.secret=").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                .hasRootCauseMessage("S2S_SECRET is required for outbound S2S authentication");
        });
    }

    private String tokenWithLifetime(Duration lifetime) {
        String claims = "{\"exp\":" + Instant.now().plus(lifetime).getEpochSecond() + "}";
        String payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(claims.getBytes(StandardCharsets.UTF_8));
        return "eyJhbGciOiJIUzI1NiJ9." + payload + ".c2lnbmF0dXJl";
    }
}
