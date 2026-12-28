package com.shiprule.error;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST),
    SERVICE_NOT_FOUND(HttpStatus.NOT_FOUND),
    REVIEW_NOT_FOUND(HttpStatus.NOT_FOUND),
    OUTBOX_EVENT_NOT_FOUND(HttpStatus.NOT_FOUND),
    STALE_VERSION(HttpStatus.CONFLICT),
    REVIEW_ALREADY_RESOLVED(HttpStatus.CONFLICT),
    OUTBOX_NOT_REPLAYABLE(HttpStatus.CONFLICT),
    SERVICE_INACTIVE(HttpStatus.UNPROCESSABLE_ENTITY),
    WEIGHT_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY),
    UNSUPPORTED_ROUTE(HttpStatus.UNPROCESSABLE_ENTITY),
    POLICY_RESTRICTED(HttpStatus.UNPROCESSABLE_ENTITY),
    CONFIRMATION_REQUIRED(HttpStatus.UNPROCESSABLE_ENTITY),
    RATE_OVERFLOW(HttpStatus.UNPROCESSABLE_ENTITY),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus httpStatus;

    ErrorCode(HttpStatus httpStatus) {
        this.httpStatus = httpStatus;
    }

    public HttpStatus httpStatus() {
        return httpStatus;
    }
}
