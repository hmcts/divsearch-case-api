package uk.gov.hmcts.reform.divsearch.web;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.handler.MappedInterceptor;

@Configuration(proxyBeanMethods = false)
class WebMvcConfig {
    private static final String[] UNAUTHENTICATED_PATHS = {
        "/health", "/health/liveness", "/health/readiness", "/prometheus",
        "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config", "/swagger-ui.html", "/swagger-ui/**"
    };

    // Actuator uses its own handler mapping, which also discovers MappedInterceptor beans.
    @Bean
    MappedInterceptor requireIdamAuthentication(IdamAuthenticationInterceptor interceptor) {
        return new MappedInterceptor(null, UNAUTHENTICATED_PATHS, interceptor);
    }

    @Bean
    MappedInterceptor requireServiceAuthentication(ServiceAuthenticationInterceptor interceptor) {
        return new MappedInterceptor(null, UNAUTHENTICATED_PATHS, interceptor);
    }
}
