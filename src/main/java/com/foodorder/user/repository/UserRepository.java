package com.foodorder.user.repository;

import com.foodorder.user.domain.User;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String normalizedEmail);
    boolean existsByEmail(String normalizedEmail);
}
