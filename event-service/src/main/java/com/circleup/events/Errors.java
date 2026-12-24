package com.circleup.events;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.DataAccessException;

@RestControllerAdvice
class Errors extends ResponseEntityExceptionHandler {
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception e,Object body,HttpHeaders headers,
            HttpStatusCode status,org.springframework.web.context.request.WebRequest request) {
        String message = switch(e) {
            case MethodArgumentNotValidException v -> v.getBindingResult().getFieldErrors().stream()
                .map(x->x.getField()+" "+x.getDefaultMessage()).findFirst().orElse("Invalid input");
            case ResponseStatusException r -> r.getReason();
            case org.springframework.http.converter.HttpMessageNotReadableException ignored -> "Check JSON, dates and allowed values";
            default -> HttpStatus.valueOf(status.value()).getReasonPhrase();
        };
        return new ResponseEntity<>(ProblemDetail.forStatusAndDetail(status,message),headers,status);
    }
    @ExceptionHandler(Exception.class)
    ProblemDetail other(Exception e) {
        if(e instanceof DuplicateKeyException)
            return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,"That entry already exists");
        logger.error("Event request failed",e);
        return ProblemDetail.forStatusAndDetail(e instanceof DataAccessException ?
                HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.INTERNAL_SERVER_ERROR,"Unable to complete request");
    }
}
