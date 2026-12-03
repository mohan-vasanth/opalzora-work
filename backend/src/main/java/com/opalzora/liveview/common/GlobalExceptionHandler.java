package com.opalzora.liveview.common;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Turns every failure into the safe envelope. Stack traces, SQL and upstream messages never reach the client. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiResponse<Void>> api(ApiException e, HttpServletRequest req) {
        ResponseEntity.BodyBuilder b = ResponseEntity.status(e.code().status());
        if (e.retryAfterSeconds() != null) b.header(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()));
        return b.body(body(e.code(), e.safeMessage(), e.fieldErrors(), req));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> invalid(MethodArgumentNotValidException e, HttpServletRequest req) {
        Map<String, String> fields = new LinkedHashMap<>();
        e.getBindingResult().getFieldErrors().forEach(fe -> fields.putIfAbsent(fe.getField(), fe.getDefaultMessage()));
        return respond(ErrorCode.VALIDATION_FAILED, null, fields, req);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ApiResponse<Void>> invalidParams(HandlerMethodValidationException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, "Some request values are not valid.", null, req);
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    ResponseEntity<ApiResponse<Void>> tooLarge(Exception e, HttpServletRequest req) {
        return respond(ErrorCode.PAYLOAD_TOO_LARGE, "A file is larger than the 10 MB limit.", null, req);
    }

    @ExceptionHandler({org.springframework.web.multipart.MultipartException.class,
            org.springframework.web.multipart.support.MissingServletRequestPartException.class})
    ResponseEntity<ApiResponse<Void>> badMultipart(Exception e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, "The upload is not valid.", null, req);
    }

    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    ResponseEntity<ApiResponse<Void>> duplicate(Exception e, HttpServletRequest req) {
        return respond(ErrorCode.CONFLICT, "This conflicts with existing information.", null, req);
    }

    @ExceptionHandler(jakarta.validation.ConstraintViolationException.class)
    ResponseEntity<ApiResponse<Void>> constraint(jakarta.validation.ConstraintViolationException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, "Some request values are not valid.", null, req);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadable(HttpMessageNotReadableException e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, "The request body is not valid.", null, req);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiResponse<Void>> mediaType(HttpMediaTypeNotSupportedException e, HttpServletRequest req) {
        return ResponseEntity.status(415).body(body(ErrorCode.VALIDATION_FAILED, "Send the request as JSON.", null, req));
    }

    /** A malformed id in the path is treated exactly like an id that does not exist (no enumeration hints). */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> typeMismatch(MethodArgumentTypeMismatchException e, HttpServletRequest req) {
        if (e.getParameter().hasParameterAnnotation(PathVariable.class)) return respond(ErrorCode.NOT_FOUND, null, null, req);
        return respond(ErrorCode.VALIDATION_FAILED, "Some request values are not valid.", null, req);
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MissingRequestCookieException.class})
    ResponseEntity<ApiResponse<Void>> missing(Exception e, HttpServletRequest req) {
        return respond(ErrorCode.VALIDATION_FAILED, "A required value is missing.", null, req);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiResponse<Void>> noRoute(NoResourceFoundException e, HttpServletRequest req) {
        return respond(ErrorCode.NOT_FOUND, null, null, req);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiResponse<Void>> method(HttpRequestMethodNotSupportedException e, HttpServletRequest req) {
        return respond(ErrorCode.METHOD_NOT_ALLOWED, null, null, req);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse<Void>> unexpected(Exception e, HttpServletRequest req) {
        log.error("Unhandled error on {} {} (requestId={})", req.getMethod(), req.getRequestURI(), RequestIdFilter.current(req), e);
        return respond(ErrorCode.SERVER, null, null, req);
    }

    private ResponseEntity<ApiResponse<Void>> respond(ErrorCode code, String message, Map<String, String> fields, HttpServletRequest req) {
        return ResponseEntity.status(code.status()).body(body(code, message, fields, req));
    }

    private ApiResponse<Void> body(ErrorCode code, String message, Map<String, String> fields, HttpServletRequest req) {
        return ApiResponse.error(code, message == null ? code.defaultMessage() : message, fields, req.getRequestURI(), RequestIdFilter.current(req));
    }
}
