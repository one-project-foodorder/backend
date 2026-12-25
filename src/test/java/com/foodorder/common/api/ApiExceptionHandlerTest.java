package com.foodorder.common.api;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionHandlerTest {
    @Test
    void optimisticConflictUsesStableNonSensitiveErrorContract() {
        var response = new ApiExceptionHandler().versionConflict();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("error")).isInstanceOfSatisfying(Map.class, error -> {
            assertThat(error.get("code")).isEqualTo("CONFLICT");
            assertThat(error.get("reason")).isEqualTo("VERSION_CONFLICT");
        });
        assertThat(response.getBody()).containsKey("requestId");
    }
}
