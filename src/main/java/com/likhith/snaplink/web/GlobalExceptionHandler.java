package com.likhith.snaplink.web;

import java.util.Map;
import java.util.stream.Collectors;

import com.likhith.snaplink.service.Exceptions.AliasAlreadyExistsException;
import com.likhith.snaplink.service.Exceptions.InvalidUrlException;
import com.likhith.snaplink.service.Exceptions.ShortUrlExpiredException;
import com.likhith.snaplink.service.Exceptions.ShortUrlNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps exceptions to RFC 7807 "problem detail" JSON responses. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ShortUrlNotFoundException.class)
    public ProblemDetail notFound(ShortUrlNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Short URL not found", e.getMessage());
    }

    @ExceptionHandler(ShortUrlExpiredException.class)
    public ProblemDetail expired(ShortUrlExpiredException e) {
        return problem(HttpStatus.GONE, "Short URL expired", e.getMessage());
    }

    @ExceptionHandler(AliasAlreadyExistsException.class)
    public ProblemDetail conflict(AliasAlreadyExistsException e) {
        return problem(HttpStatus.CONFLICT, "Alias already exists", e.getMessage());
    }

    @ExceptionHandler(InvalidUrlException.class)
    public ProblemDetail invalidUrl(InvalidUrlException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail unreadable(HttpMessageNotReadableException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", "Request body is missing or is not valid JSON");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail validation(MethodArgumentNotValidException e) {
        Map<String, String> errors = e.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.toMap(
                        fe -> fe.getField(),
                        fe -> fe.getDefaultMessage() == null ? "invalid" : fe.getDefaultMessage(),
                        (first, second) -> first));
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "Validation failed", "One or more fields are invalid");
        pd.setProperty("errors", errors);
        return pd;
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        return pd;
    }
}
