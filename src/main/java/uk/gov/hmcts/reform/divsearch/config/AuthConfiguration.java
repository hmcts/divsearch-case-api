package uk.gov.hmcts.reform.divsearch.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.Assert;
import uk.gov.hmcts.reform.authorisation.ServiceAuthorisationApi;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGenerator;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGeneratorFactory;

@Configuration(proxyBeanMethods = false)
public class AuthConfiguration {
    @Bean
    AuthTokenGenerator serviceAuthTokenGenerator(
        @Value("${idam.s2s-auth.secret}") String secret,
        @Value("${idam.s2s-auth.microservice}") String service,
        ServiceAuthorisationApi serviceAuth
    ) {
        Assert.hasText(secret, "S2S_SECRET is required for outbound S2S authentication");
        return AuthTokenGeneratorFactory.createDefaultGenerator(secret, service, serviceAuth, Duration.ofMinutes(5));
    }
}
