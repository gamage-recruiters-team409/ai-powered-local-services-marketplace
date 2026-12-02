package com.gamagerecruiters.marketplace.modules.auth.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;

@Repository
public interface UserRepository extends MongoRepository<User, String> {

    Optional<User> findByEmail(String email);

    Optional<User> findByGoogleId(String googleId);

    Optional<User> findByPhone(String phone);

    List<User> findByPhoneIn(Collection<String> phones);

    boolean existsByEmail(String email);

    boolean existsByPhone(String phone);

    boolean existsByPhoneIn(Collection<String> phones);

    boolean existsByRole(Role role);

    long countByRoleAndStatus(Role role, UserStatus status);
}
