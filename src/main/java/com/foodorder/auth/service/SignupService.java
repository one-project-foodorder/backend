package com.foodorder.auth.service;

import com.foodorder.common.api.ApiException;
import com.foodorder.user.domain.User;
import com.foodorder.user.repository.UserRepository;
import jakarta.validation.Validator;
import java.time.Instant;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
public class SignupService {
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Validator validator;

    public SignupService(UserRepository users, PasswordEncoder passwordEncoder, Validator validator) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.validator = validator;
    }

    public User signup(JsonNode body) {
        SignupInput input = SignupInput.fromJson(body);
        var violations = validator.validate(input);
        if (!violations.isEmpty()) {
            String field = violations.iterator().next().getPropertyPath().toString();
            throw ApiException.invalidField(field, "입력 형식을 확인해 주세요.");
        }
        if (users.existsByEmail(input.email())) {
            throw ApiException.duplicateEmail();
        }

        // Compute the expensive hash before opening the repository's insert transaction.
        // The database unique constraint remains authoritative for concurrent registrations.
        String passwordHash = passwordEncoder.encode(input.password());
        try {
            return users.saveAndFlush(User.registerCustomer(input.email(), passwordHash, input.nickname(), Instant.now()));
        } catch (DataIntegrityViolationException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation) {
                    if ("uq_users_email".equals(violation.getConstraintName())) {
                        throw ApiException.duplicateEmail();
                    }
                    if ("ck_users_email_normalized".equals(violation.getConstraintName())) {
                        throw ApiException.invalidField("email", "이메일 형식을 확인해 주세요.");
                    }
                }
            }
            throw exception;
        }
    }
}
