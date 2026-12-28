package com.shiprule.error;

import com.shiprule.observability.CorrelationIdContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Order(-1)
@RestControllerAdvice(basePackages = {"com.shiprule.pricing.rest", "com.shiprule.shipment"})
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(DomainException.class)
    public ProblemDetail handleDomainException(DomainException ex) {
        return buildProblemDetail(ex.getErrorCode(), ex.getMessage(), null);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }
        ProblemDetail problem = buildProblemDetail(
                ErrorCode.INVALID_REQUEST,
                "One or more request fields failed validation.",
                fieldErrors
        );
        return ResponseEntity.status(ErrorCode.INVALID_REQUEST.httpStatus()).headers(headers).body(problem);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        ProblemDetail problem = buildProblemDetail(
                ErrorCode.INVALID_REQUEST,
                "Request body is malformed or contains invalid field types.",
                null
        );
        return ResponseEntity.status(ErrorCode.INVALID_REQUEST.httpStatus()).headers(headers).body(problem);
    }

    @ExceptionHandler({
            DataAccessResourceFailureException.class,
            TransientDataAccessException.class,
            CannotCreateTransactionException.class,
            QueryTimeoutException.class
    })
    public ProblemDetail handleDatabaseUnavailable(Exception ex) {
        log.error("Database unavailable during API request", ex);
        return buildProblemDetail(
                ErrorCode.SERVICE_UNAVAILABLE,
                "Required data store is temporarily unavailable. Please retry.",
                null
        );
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleDataIntegrityViolation(DataIntegrityViolationException ex) {
        log.error("Unexpected database integrity constraint violation during API request", ex);
        return buildProblemDetail(
                ErrorCode.INTERNAL_ERROR,
                "A persistence constraint prevented completing the request.",
                null
        );
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        if (InfrastructureExceptionClassifier.isTransientDatabaseFailure(ex)) {
            return handleDatabaseUnavailable(ex);
        }
        log.error("Unhandled exception during API request", ex);
        return buildProblemDetail(
                ErrorCode.INTERNAL_ERROR,
                "An unexpected error occurred while processing the request.",
                null
        );
    }

    private ProblemDetail buildProblemDetail(ErrorCode code, String detail, Map<String, String> fieldErrors) {
        HttpStatus status = code.httpStatus();
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("urn:shiprule:error:" + code.name().toLowerCase(Locale.ROOT)));
        problem.setTitle(status.getReasonPhrase());
        problem.setProperty("errorCode", code.name());
        problem.setProperty("correlationId", CorrelationIdContext.currentOrGenerate());
        problem.setProperty("timestamp", Instant.now().toString());
        if (fieldErrors != null && !fieldErrors.isEmpty()) {
            problem.setProperty("fieldErrors", fieldErrors);
        }
        return problem;
    }
}
