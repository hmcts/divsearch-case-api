package uk.gov.hmcts.reform.divsearch.draft;

import lombok.Getter;

public class DraftException extends RuntimeException {
    public enum Code {
        WORKFLOW_UNAVAILABLE,
        DRAFT_CREATION_UNCONFIRMED,
        DRAFT_ACCESS_PENDING,
        ACTIVE_DRAFT_LOOKUP_UNAVAILABLE,
        REQUEST_NOT_FOUND,
        REQUEST_CONFLICT,
        REQUEST_UPDATE_UNCONFIRMED
    }

    @Getter
    private final Code code;

    public DraftException(Code code) {
        this(code, null);
    }

    public DraftException(Code code, Throwable cause) {
        super(code.name(), cause);
        this.code = code;
    }

    static DraftException fromCcdFailure(CcdDraftGateway.Failure failure) {
        var code = switch (failure.getReason()) {
            case NOT_FOUND -> Code.REQUEST_NOT_FOUND;
            case CONFLICT -> Code.REQUEST_CONFLICT;
            case UNCONFIRMED, MISSING_EVENT_TOKEN -> Code.REQUEST_UPDATE_UNCONFIRMED;
            case SERVICE_AUTH_UNAVAILABLE -> Code.WORKFLOW_UNAVAILABLE;
        };
        return new DraftException(code, failure);
    }
}
