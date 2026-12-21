package uk.gov.hmcts.reform.divsearch.web;

import feign.FeignException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import uk.gov.hmcts.reform.idam.client.IdamClient;

@Component
class IdamAuthenticationInterceptor implements HandlerInterceptor {
    static final String VERIFIED_USER_ID = "divsearch.verifiedUserId";
    static final String VERIFIED_USER_EMAIL = "divsearch.verifiedUserEmail";
    static final String VERIFIED_USER_ROLES = "divsearch.verifiedUserRoles";
    private static final String BEARER = "Bearer ";
    private final IdamClient idamClient;

    IdamAuthenticationInterceptor(@Lazy IdamClient idamClient) {
        this.idamClient = idamClient;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())
            || authorization.substring(BEARER.length()).isBlank()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }

        try {
            var user = idamClient.getUserInfo(BEARER + authorization.substring(BEARER.length()));
            if (user != null && user.getUid() != null && !user.getUid().isBlank()) {
                request.setAttribute(VERIFIED_USER_ID, user.getUid());
                request.setAttribute(VERIFIED_USER_EMAIL, user.getSub());
                request.setAttribute(VERIFIED_USER_ROLES, user.getRoles() == null ? List.of() : user.getRoles());
                return true;
            }
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        } catch (FeignException.Unauthorized | FeignException.Forbidden exception) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        } catch (FeignException exception) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        }
        return false;
    }
}
