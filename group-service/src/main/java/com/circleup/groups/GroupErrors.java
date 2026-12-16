package com.circleup.groups;

import jakarta.validation.ConstraintViolationException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

final class GroupProblem extends RuntimeException {
    final HttpStatus status;
    final String code;

    GroupProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static GroupProblem unauthorized() {
        return new GroupProblem(HttpStatus.UNAUTHORIZED, "invalid_identity", "Authentication is required.");
    }

    static GroupProblem forbidden(String code, String detail) {
        return new GroupProblem(HttpStatus.FORBIDDEN, code, detail);
    }

    static GroupProblem notFound(String code, String detail) {
        return new GroupProblem(HttpStatus.NOT_FOUND, code, detail);
    }

    static GroupProblem conflict(String code, String detail) {
        return new GroupProblem(HttpStatus.CONFLICT, code, detail);
    }

    static GroupProblem badRequest(String code, String detail) {
        return new GroupProblem(HttpStatus.BAD_REQUEST, code, detail);
    }

    static GroupProblem dependency(String code, String detail) {
        return new GroupProblem(HttpStatus.SERVICE_UNAVAILABLE, code, detail);
    }
}

@RestControllerAdvice
class GroupErrors {
    @ExceptionHandler(GroupProblem.class)
    ResponseEntity<Map<String, String>> domainError(GroupProblem problem) {
        return ResponseEntity.status(problem.status)
            .body(Map.of("code", problem.code, "message", problem.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class, ConstraintViolationException.class, HandlerMethodValidationException.class})
    ResponseEntity<Map<String, String>> invalidBody() {
        return domainError(GroupProblem.badRequest("invalid_input", "Check the request fields and their types."));
    }
}
