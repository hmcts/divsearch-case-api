package uk.gov.hmcts.reform.divsearch.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.actuate.endpoint.web.AbstractWebMvcEndpointHandlerMapping;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;
import uk.gov.hmcts.ccd.sdk.runtime.CallbackController;
import uk.gov.hmcts.reform.authorisation.ServiceAuthorisationApi;
import uk.gov.hmcts.reform.authorisation.exceptions.InvalidTokenException;
import uk.gov.hmcts.reform.authorisation.exceptions.ServiceException;
import uk.gov.hmcts.reform.authorisation.validators.AuthTokenValidator;
import uk.gov.hmcts.reform.authorisation.validators.ServiceAuthTokenValidator;

import static uk.gov.hmcts.reform.authorisation.filters.ServiceAuthFilter.AUTHORISATION;

@Component
class ServiceAuthenticationInterceptor implements HandlerInterceptor {
    private static final String BEARER = "Bearer ";
    private static final String CCD_DATA = "ccd_data";
    private final AuthTokenValidator tokenValidator;
    private final List<String> authorisedServices;
    private final String frontendService;

    ServiceAuthenticationInterceptor(
        @Lazy ServiceAuthorisationApi serviceAuth,
        @Value("${s2s-authorised.services}") List<String> authorisedServices,
        @Value("${divsearch.frontend-s2s-service}") String frontendService
    ) {
        tokenValidator = new ServiceAuthTokenValidator(serviceAuth);
        this.authorisedServices = authorisedServices;
        this.frontendService = frontendService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String token = request.getHeader(AUTHORISATION);
        if (token == null || token.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        String serviceName;
        try {
            serviceName = tokenValidator.getServiceName(token.regionMatches(true, 0, BEARER, 0, BEARER.length())
                ? token
                : BEARER + token);
        } catch (InvalidTokenException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        } catch (ServiceException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }

        if (serviceName == null || !authorisedServices.contains(serviceName) || !allowsHandler(serviceName, handler)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return true;
    }

    private boolean allowsHandler(String service, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            // Resource handlers retain their usual responses, including 404 for unmapped application URLs.
            return handler instanceof ResourceHttpRequestHandler;
        }
        var handlerOwner = method.getBeanType().getEnclosingClass();
        if (handlerOwner != null && AbstractWebMvcEndpointHandlerMapping.class.isAssignableFrom(handlerOwner)) {
            // Non-exempt Actuator endpoints still require IDAM and an allowlisted service.
            return true;
        }
        if (CallbackController.class.isAssignableFrom(method.getBeanType())) {
            return matches(RequiresService.Caller.CCD_DATA, service);
        }
        var requirement = method.getMethodAnnotation(RequiresService.class);
        if (requirement == null) {
            requirement = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), RequiresService.class);
        }
        return requirement != null && matches(requirement.value(), service);
    }

    private boolean matches(RequiresService.Caller caller, String service) {
        return switch (caller) {
            case FRONTEND -> frontendService.equals(service);
            case CCD_DATA -> CCD_DATA.equals(service);
        };
    }
}
