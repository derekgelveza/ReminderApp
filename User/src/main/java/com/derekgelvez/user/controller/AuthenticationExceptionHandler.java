package com.derekgelvez.user.controller;

import com.derekgelvez.user.exception.ApiException;
import com.derekgelvez.user.response.MessageResponse;
import io.jsonwebtoken.JwtException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class AuthenticationExceptionHandler {
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<MessageResponse> handleBadCredentials(BadCredentialsException exception) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new MessageResponse("Invalid email or password"));
    }

    // Expired/invalid JWTs, or a token whose account no longer exists, mean the client must log in again.
    @ExceptionHandler({JwtException.class, UsernameNotFoundException.class})
    public ResponseEntity<MessageResponse> handleSessionExpired(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new MessageResponse("Your session has expired. Please log in again."));
    }

    // Only messages written for clients are returned; other exceptions fall through to a generic 500.
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<MessageResponse> handleApiException(ApiException exception) {
        return ResponseEntity.status(exception.getStatus())
                .body(new MessageResponse(exception.getMessage()));
    }
}
