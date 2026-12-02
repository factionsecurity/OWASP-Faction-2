package com.faction.clientportal.audit;

import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes and reads the user access log.
 *
 * <p>A write never breaks the action being logged. Each one runs in its own transaction
 * ({@code REQUIRES_NEW}), so it neither joins nor can roll back the caller's, and any failure is
 * logged at ERROR and swallowed. The transaction is opened programmatically inside the
 * try/catch rather than with an annotation: a failed save leaves its transaction rollback-only,
 * and the resulting commit failure would otherwise surface from outside the method's own catch.
 */
@Slf4j
@Service
public class UserAccessLogService {

    static final int MAX_USERNAME = 255;

    private final UserAccessLogRepository repository;
    private final UserRepository userRepository;
    private final TransactionTemplate newTransaction;

    public UserAccessLogService(UserAccessLogRepository repository, UserRepository userRepository,
                                PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.userRepository = userRepository;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void signedIn(User user, UserAccessLog.Method method, ClientInfo client) {
        write(UserAccessLog.Event.SIGN_IN, method, user == null ? null : user.getId(),
                user == null ? null : user.getUsername(), null, client);
    }

    /**
     * The name on a failed sign-in is recorded with only its first and last characters showing:
     * people type passwords into the username box, and a secret must not be readable in the log.
     * When the name matched an account the row still carries that account's id.
     */
    public void signInFailed(String usernameAsTyped, User userOrNull, UserAccessLog.Method method,
                             UserAccessLog.FailureReason reason, ClientInfo client) {
        write(UserAccessLog.Event.SIGN_IN_FAILED, method, userOrNull == null ? null : userOrNull.getId(),
                masked(usernameAsTyped), reason, client);
    }

    /** {@code jordan@acme.com} becomes {@code j...m}; one or two characters become {@code ...}. */
    static String masked(String typed) {
        if (typed == null || typed.isEmpty()) {
            return typed;
        }
        if (typed.length() <= 2) {
            return "...";
        }
        return typed.charAt(0) + "..." + typed.charAt(typed.length() - 1);
    }

    public void signedOut(User user, ClientInfo client) {
        write(UserAccessLog.Event.SIGN_OUT, null, user == null ? null : user.getId(),
                user == null ? null : user.getUsername(), null, client);
    }

    /**
     * Sign-out for the name on a token. The account lookup is part of the never-throws path, so a
     * failure there cannot break the logout. An unknown name (a system key, say) records nothing.
     */
    public void signedOut(String username, ClientInfo client) {
        try {
            userRepository.findByUsername(username).ifPresent(user -> signedOut(user, client));
        } catch (Exception e) {
            log.error("Could not record SIGN_OUT in the user access log", e);
        }
    }

    private void write(UserAccessLog.Event event, UserAccessLog.Method method, String userId, String username,
                       UserAccessLog.FailureReason reason, ClientInfo client) {
        try {
            UserAccessLog row = UserAccessLog.builder()
                    .createdAt(LocalDateTime.now(ZoneOffset.UTC))
                    .event(event).method(method).userId(userId).username(username).failureReason(reason)
                    .ipAddress(client == null ? null : client.ipAddress())
                    .userAgent(client == null ? null : client.userAgent())
                    .build();
            newTransaction.executeWithoutResult(status -> repository.save(row));
        } catch (Exception e) {
            log.error("Could not record {} in the user access log", event, e);
        }
    }

    /** Rows matching the filters, newest first. Every filter is optional. */
    public Page<UserAccessLog> find(LocalDateTime from, LocalDateTime to, String username,
                                    UserAccessLog.Event event, Pageable pageable) {
        return repository.findAll(filter(from, to, username, event), pageable);
    }

    private static Specification<UserAccessLog> filter(LocalDateTime from, LocalDateTime to, String username,
                                                       UserAccessLog.Event event) {
        return (root, query, cb) -> {
            List<jakarta.persistence.criteria.Predicate> all = new ArrayList<>();
            if (from != null) all.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            if (to != null) all.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            if (event != null) all.add(cb.equal(root.get("event"), event));
            if (username != null && !username.isBlank()) {
                String escaped = username.trim().toLowerCase()
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
                all.add(cb.like(cb.lower(root.get("username")), "%" + escaped + "%", '\\'));
            }
            return cb.and(all.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
    }
}
