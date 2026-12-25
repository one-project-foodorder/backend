package com.foodorder.auth.service;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
class PasswordConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        // Project-approved strengthened Argon2id: 64 MiB, 3 iterations, parallelism 1.
        return new Argon2PasswordEncoder(16, 32, 1, 65536, 3);
    }
}
