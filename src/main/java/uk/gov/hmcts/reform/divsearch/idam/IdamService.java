package uk.gov.hmcts.reform.divsearch.idam;

import feign.FeignException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.reform.idam.client.IdamClient;
import uk.gov.hmcts.reform.idam.client.OAuth2Configuration;
import uk.gov.hmcts.reform.idam.client.models.UserInfo;

@Service
@Slf4j
public class IdamService {
    private static final Duration TOKEN_LIFETIME_IN_CACHE = Duration.ofHours(2);

    private final IdamClient idamClient;
    private final OAuth2Configuration oauth2;
    private final String username;
    private final String password;
    private final Clock clock;
    private CachedToken cachedToken;

    @Autowired
    public IdamService(
        IdamClient idamClient,
        OAuth2Configuration oauth2,
        @Value("${idam.systemupdate.username}") String username,
        @Value("${idam.systemupdate.password}") String password
    ) {
        this(idamClient, oauth2, username, password, Clock.systemUTC());
    }

    IdamService(IdamClient idamClient, OAuth2Configuration oauth2, String username, String password,
        Clock clock) {
        this.idamClient = idamClient;
        this.oauth2 = oauth2;
        this.username = username;
        this.password = password;
        this.clock = clock;
    }

    public SystemUpdateUser retrieveSystemUpdateUserDetails() {
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)
            || !StringUtils.hasText(oauth2.getClientId()) || !StringUtils.hasText(oauth2.getClientSecret())) {
            log.warn("DA Search system-update IDAM credentials are not configured");
            throw new SystemUpdateAuthenticationException(null);
        }
        try {
            var token = systemUpdateToken();
            return verifySystemUpdateUser(token);
        } catch (FeignException exception) {
            log.warn("DA Search system-update IDAM authentication failed with downstream status {}",
                exception.status());
            throw new SystemUpdateAuthenticationException(exception);
        }
    }

    private SystemUpdateUser verifySystemUpdateUser(CachedToken token) {
        var user = getUserInfo(token);
        if (user == null || !StringUtils.hasText(user.getUid())) {
            log.warn("IDAM returned no user ID for the DA Search system-update user");
            throw new SystemUpdateAuthenticationException(null);
        }
        return new SystemUpdateUser(user.getUid(), token.bearerToken());
    }

    private UserInfo getUserInfo(CachedToken token) {
        try {
            return idamClient.getUserInfo(token.bearerToken());
        } catch (FeignException.Unauthorized | FeignException.Forbidden exception) {
            invalidate(token);
            throw exception;
        }
    }

    private synchronized CachedToken systemUpdateToken() {
        if (cachedToken != null && clock.instant().isBefore(cachedToken.expiresAt())) {
            return cachedToken;
        }

        var response = idamClient.getAccessTokenResponse(username, password);
        if (response == null || !StringUtils.hasText(response.accessToken)) {
            log.warn("IDAM returned no access token for the DA Search system-update user");
            throw new SystemUpdateAuthenticationException(null);
        }
        cachedToken = new CachedToken("Bearer " + response.accessToken,
            clock.instant().plus(TOKEN_LIFETIME_IN_CACHE));
        return cachedToken;
    }

    private synchronized void invalidate(CachedToken token) {
        if (cachedToken == token) {
            cachedToken = null;
        }
    }

    public static class SystemUpdateAuthenticationException extends RuntimeException {
        SystemUpdateAuthenticationException(Throwable cause) {
            super("System-update IDAM authentication failed", cause);
        }
    }

    public record SystemUpdateUser(String id, String bearerToken) {
    }

    private record CachedToken(String bearerToken, Instant expiresAt) {
    }
}
