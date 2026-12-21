package uk.gov.hmcts.reform.divsearch.web;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import uk.gov.hmcts.reform.divsearch.draft.DraftException;

@RestControllerAdvice
@Slf4j
class GlobalExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler(DraftException.class)
    ResponseEntity<ProblemDetail> handleDraftException(DraftException exception) {
        var response = switch (exception.getCode()) {
            case WORKFLOW_UNAVAILABLE ->
                ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                    "Case service is temporarily unavailable");
            case DRAFT_CREATION_UNCONFIRMED ->
                ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "CCD draft creation could not be confirmed");
            case DRAFT_ACCESS_PENDING ->
                ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY,
                    "Draft created but requester access is pending");
            case ACTIVE_DRAFT_LOOKUP_UNAVAILABLE -> ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Active request lookup is temporarily unavailable");
            case REQUEST_NOT_FOUND ->
                ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Request not found");
            case REQUEST_CONFLICT ->
                ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "The request has changed or the action is blocked");
            case REQUEST_UPDATE_UNCONFIRMED ->
                ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "CCD could not confirm the request update");
        };
        response.setProperty("code", exception.getCode().name());
        return ResponseEntity.of(response).cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpectedException(Exception exception) {
        log.error("Unhandled MVC exception of type {}", exception.getClass().getName());
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }
}
