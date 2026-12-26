package com.tomatolive.common.error;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Translates exceptions across all controllers into the standard {@link ApiError} format.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApiException(ApiException ex, HttpServletRequest request) {
        HttpStatus status = ex.getStatus();
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                ex.getCode(),
                ex.getMessage(),
                request.getRequestURI()
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> details = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            details.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }
        HttpStatus status = HttpStatus.BAD_REQUEST;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                "VALIDATION_ERROR",
                "Request validation failed.",
                request.getRequestURI(),
                details
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiError> handleConstraintViolation(
            ConstraintViolationException ex,
            HttpServletRequest request
    ) {
        Map<String, String> details = new LinkedHashMap<>();
        ex.getConstraintViolations().forEach(v ->
                details.putIfAbsent(v.getPropertyPath().toString(), v.getMessage())
        );
        HttpStatus status = HttpStatus.BAD_REQUEST;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                "CONSTRAINT_VIOLATION",
                "One or more request parameters are invalid.",
                request.getRequestURI(),
                details
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleMalformedBody(
            HttpMessageNotReadableException ex,
            HttpServletRequest request
    ) {
        HttpStatus status = HttpStatus.BAD_REQUEST;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                "MALFORMED_REQUEST_BODY",
                "Request body is missing or cannot be parsed.",
                request.getRequestURI()
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiError> handleMissingHeader(
            MissingRequestHeaderException ex,
            HttpServletRequest request
    ) {
        HttpStatus status = HttpStatus.BAD_REQUEST;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                "MISSING_HEADER",
                "Required header '" + ex.getHeaderName() + "' is missing.",
                request.getRequestURI()
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiError> handleMissingParam(
            MissingServletRequestParameterException ex,
            HttpServletRequest request
    ) {
        HttpStatus status = HttpStatus.BAD_REQUEST;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                "MISSING_PARAMETER",
                "Required query parameter '" + ex.getParameterName() + "' is missing.",
                request.getRequestURI()
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request
    ) {
        HttpStatus status = HttpStatus.BAD_REQUEST;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                "INVALID_PARAMETER_TYPE",
                "Parameter '" + ex.getName() + "' has an invalid value.",
                request.getRequestURI()
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethodNotAllowed(
            HttpRequestMethodNotSupportedException ex,
            HttpServletRequest request
    ) {
        HttpStatus status = HttpStatus.METHOD_NOT_ALLOWED;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                "METHOD_NOT_ALLOWED",
                ex.getMessage(),
                request.getRequestURI()
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(NoResourceFoundException ex, HttpServletRequest request) {
        HttpStatus status = HttpStatus.NOT_FOUND;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                "NOT_FOUND",
                "The requested resource was not found.",
                request.getRequestURI()
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrity(
            DataIntegrityViolationException ex,
            HttpServletRequest request
    ) {
        String message = ex.getMostSpecificCause() != null ? ex.getMostSpecificCause().getMessage() : "";
        String code = "CONFLICT";
        String userMessage = "The request conflicts with an existing resource or constraint.";

        if (message.contains("uq_restaurant_apps_one_pending")) {
            code = "APPLICATION_ALREADY_PENDING";
            userMessage = "You already have a pending restaurant application.";
        } else if (message.contains("uq_rider_apps_one_pending")) {
            code = "APPLICATION_ALREADY_PENDING";
            userMessage = "You already have a pending rider application.";
        } else if (message.contains("uq_menu_items_restaurant_name_lower")) {
            code = "DUPLICATE_MENU_ITEM";
            userMessage = "A menu item with this name already exists for this restaurant.";
        } else if (message.contains("uq_restaurant_profiles_user")) {
            code = "RESTAURANT_ALREADY_EXISTS";
            userMessage = "This user already owns a restaurant profile.";
        } else if (message.contains("uq_rider_profiles_user")) {
            code = "RIDER_ALREADY_EXISTS";
            userMessage = "This user already has a rider profile.";
        } else if (message.contains("uq_users_email")) {
            code = "EMAIL_ALREADY_EXISTS";
            userMessage = "An account with this email already exists.";
        } else if (message.contains("uq_orders_customer_idempotency_key")) {
            code = "IDEMPOTENCY_KEY_CONFLICT";
            userMessage = "An order with this Idempotency-Key already exists.";
        } else if (message.contains("uq_payment_webhook_events_event_id")) {
            code = "DUPLICATE_WEBHOOK_EVENT";
            userMessage = "This webhook event has already been processed.";
        } else if (message.contains("uq_payments_one_succeeded_per_order")) {
            code = "PAYMENT_ALREADY_COMPLETED";
            userMessage = "This order has already been paid.";
        } else if (message.contains("uq_payments_one_pending_per_order")) {
            code = "PAYMENT_ALREADY_PENDING";
            userMessage = "A payment attempt is already pending for this order.";
        } else if (message.contains("uq_delivery_offers_one_accepted_per_order")) {
            code = "ORDER_ALREADY_ASSIGNED";
            userMessage = "This order has already been accepted by another rider.";
        } else if (message.contains("uq_delivery_offers_order_rider")) {
            code = "DUPLICATE_DELIVERY_OFFER";
            userMessage = "This rider has already received an offer for this order.";
        } else if (message.contains("chk_rider_profiles_capacity_limit")) {
            code = "RIDER_CAPACITY_EXCEEDED";
            userMessage = "Rider does not have sufficient available capacity.";
        } else if (message.contains("uq_outbox_aggregate_event_generation")) {
            code = "DUPLICATE_OUTBOX_EVENT";
            userMessage = "Dispatch event for this generation already exists.";
        }

        HttpStatus status = HttpStatus.CONFLICT;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                code,
                userMessage,
                request.getRequestURI()
        );
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception for {} {}", request.getMethod(), request.getRequestURI(), ex);
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        ApiError body = ApiError.of(
                status.value(),
                status.getReasonPhrase(),
                "INTERNAL_SERVER_ERROR",
                "An unexpected error occurred.",
                request.getRequestURI()
        );
        return ResponseEntity.status(status).body(body);
    }
}
