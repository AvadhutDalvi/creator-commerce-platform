
package com.creatorcommerce.platform.common.exception;

import com.creatorcommerce.platform.common.response.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler =
            new GlobalExceptionHandler();

    @Test
    void shouldHandleUnexpectedException() {

        Exception exception = new RuntimeException("Database failure");

        ResponseEntity<ApiResponse<Void>> response =
                handler.handleGlobalException(exception);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR,
                response.getStatusCode());

        assertNotNull(response.getBody());
        assertFalse(response.getBody().success());

        assertEquals("An unexpected error occurred",
                response.getBody().message());

        assertNotNull(response.getBody().timestamp());
    }

    @Test
    void shouldHandleValidationException() {

        BindingResult bindingResult = mock(BindingResult.class);

        when(bindingResult.getFieldErrors()).thenReturn(List.of());

        MethodArgumentNotValidException exception =
                new MethodArgumentNotValidException(
                        mock(MethodParameter.class),
                        bindingResult
                );

        ResponseEntity<ApiResponse<Map<String, String>>> response =
                handler.handleValidationException(exception);

        assertEquals(HttpStatus.BAD_REQUEST,
                response.getStatusCode());

        assertNotNull(response.getBody());
        assertFalse(response.getBody().success());

        assertEquals("Validation failed",
                response.getBody().message());

        assertNotNull(response.getBody().data());
        assertTrue(response.getBody().data().isEmpty());
    }

    @Test
    void shouldReturnAllFieldValidationErrors() {

        BindingResult bindingResult = mock(BindingResult.class);

        List<FieldError> fieldErrors = List.of(
                new FieldError("user", "name", "Name is required"),
                new FieldError("user", "email", "Enter a valid email address"),
                new FieldError("user", "password",
                        "Password must contain at least 8 characters")
        );

        when(bindingResult.getFieldErrors()).thenReturn(fieldErrors);

        MethodArgumentNotValidException exception =
                new MethodArgumentNotValidException(
                        mock(MethodParameter.class),
                        bindingResult
                );

        ResponseEntity<ApiResponse<Map<String, String>>> response =
                handler.handleValidationException(exception);

        assertEquals(HttpStatus.BAD_REQUEST,
                response.getStatusCode());

        assertNotNull(response.getBody());
        assertFalse(response.getBody().success());

        Map<String, String> errors = response.getBody().data();

        assertNotNull(errors);
        assertEquals(3, errors.size());

        assertEquals("Name is required", errors.get("name"));

        assertEquals("Enter a valid email address",
                errors.get("email"));

        assertEquals("Password must contain at least 8 characters",
                errors.get("password"));
    }


    @Test
    void shouldHandleResourceNotFoundException() {

        ResourceNotFoundException exception =
                new ResourceNotFoundException("Creator profile not found");

        ResponseEntity<ApiResponse<Void>> response =
                handler.handleResourceNotFoundException(exception);

        assertEquals(HttpStatus.NOT_FOUND,
                response.getStatusCode());

        assertNotNull(response.getBody());
        assertFalse(response.getBody().success());

        assertEquals("Creator profile not found",
                response.getBody().message());

        assertNull(response.getBody().data());
        assertNotNull(response.getBody().timestamp());
    }


    @Test
    void shouldHandleResourceConflictException() {

        ResourceConflictException exception =
                new ResourceConflictException(
                        "An account with this email already exists"
                );

        ResponseEntity<ApiResponse<Void>> response =
                handler.handleResourceConflictException(exception);

        assertEquals(HttpStatus.CONFLICT,
                response.getStatusCode());

        assertNotNull(response.getBody());
        assertFalse(response.getBody().success());

        assertEquals("An account with this email already exists",
                response.getBody().message());

        assertNull(response.getBody().data());
        assertNotNull(response.getBody().timestamp());
    }


    @Test
    void shouldKeepFirstErrorWhenFieldHasMultipleValidationErrors() {

        BindingResult bindingResult = mock(BindingResult.class);

        List<FieldError> fieldErrors = List.of(
                new FieldError("user", "email", "Email is required"),
                new FieldError("user", "email", "Enter a valid email address"),
                new FieldError("user", "name", "Name is required")
        );

        when(bindingResult.getFieldErrors()).thenReturn(fieldErrors);

        MethodArgumentNotValidException exception =
                new MethodArgumentNotValidException(
                        mock(MethodParameter.class),
                        bindingResult
                );

        ResponseEntity<ApiResponse<Map<String, String>>> response =
                handler.handleValidationException(exception);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());

        Map<String, String> errors = response.getBody().data();

        assertEquals(2, errors.size());

        assertEquals("Email is required", errors.get("email"));
        assertEquals("Name is required", errors.get("name"));
    }

    @Test
    void shouldHandleMethodNotSupportedExceptionWith405() {

        HttpRequestMethodNotSupportedException exception =
                new HttpRequestMethodNotSupportedException("DELETE", List.of("GET"));

        ResponseEntity<ApiResponse<Void>> response =
                handler.handleMethodNotSupportedException(exception);

        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, response.getStatusCode());
        assertNotNull(response.getBody());
        assertFalse(response.getBody().success());
        assertEquals("HTTP method not allowed for this endpoint",
                response.getBody().message());
        assertNull(response.getBody().data());
        assertNotNull(response.getBody().timestamp());
    }

}
