package com.foodorder.auth.service;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
class PasswordConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        // OWASP Argon2id minimum baseline: 19 MiB, 2 iterations, parallelism 1.
        return new Argon2PasswordEncoder(16, 32, 1, 19456, 2);
    }
}
