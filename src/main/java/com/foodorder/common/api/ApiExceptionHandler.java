package com.foodorder.common.api;

import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiExceptionHandler {
    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<Map<String, Object>> versionConflict() {
        return ResponseEntity.status(409).body(ApiResponses.failure("CONFLICT", "VERSION_CONFLICT",
                "다른 요청으로 정보가 변경되었습니다. 다시 조회해 주세요.", List.of()));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, Object>> databaseFailure() {
        Map<String, Object> body = ApiResponses.failure(
                "INTERNAL_ERROR", "INTERNAL_ERROR", "요청을 처리하지 못했습니다.", List.of());
        // Do not log exceptions or SQL that may contain submitted personal data.
        LoggerFactory.getLogger(ApiExceptionHandler.class).error("Database operation failed; requestId={}", body.get("requestId"));
        return ResponseEntity.internalServerError().body(body);
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> handleApiException(ApiException exception) {
        return ResponseEntity.status(exception.getStatus()).body(ApiResponses.failure(
                exception.getCode(), exception.getReason(), exception.getMessage(), exception.getFields()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> invalidJson() {
        return ResponseEntity.badRequest().body(ApiResponses.failure(
                "VALIDATION_ERROR", "INVALID_FIELD", "요청 본문을 확인해 주세요.", List.of()));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, Object>> invalidMediaType() {
        return ResponseEntity.badRequest().body(ApiResponses.failure(
                "VALIDATION_ERROR", "INVALID_FIELD", "JSON 요청 본문이 필요합니다.", List.of()));
    }
}
