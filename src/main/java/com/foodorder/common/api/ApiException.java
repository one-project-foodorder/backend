package com.foodorder.common.api;

import java.util.List;
import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final String reason;
    private final List<ApiResponses.FieldError> fields;

    public ApiException(HttpStatus status, String code, String reason, String message, List<ApiResponses.FieldError> fields) {
        super(message);
        this.status = status;
        this.code = code;
        this.reason = reason;
        this.fields = List.copyOf(fields);
    }

    public static ApiException invalidField(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "INVALID_FIELD",
                "입력값을 확인해 주세요.", List.of(new ApiResponses.FieldError(field, message)));
    }

    public static ApiException duplicateEmail() {
        return new ApiException(HttpStatus.CONFLICT, "CONFLICT", "EMAIL_DUPLICATE",
                "이미 사용 중인 이메일입니다.", List.of());
    }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
    public String getReason() { return reason; }
    public List<ApiResponses.FieldError> getFields() { return fields; }
}
