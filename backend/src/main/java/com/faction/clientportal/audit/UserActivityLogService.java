package com.faction.clientportal.audit;

import com.faction.clientportal.model.ApiKey;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.ApiKeyRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.security.AssumedRole;
import jakarta.persistence.criteria.Predicate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Writes and reads the user activity log.
 *
 * <p>A write never breaks the action being logged. Each one runs in its own transaction
 * ({@code REQUIRES_NEW}), so it neither joins nor can roll back the caller's, and any failure —
 * including the lookups that name the actor, key and role — is logged at ERROR and swallowed. The
 * transaction is opened programmatically inside the try/catch rather than with an annotation: a
 * failed save leaves its transaction rollback-only, and the resulting commit failure would
 * otherwise surface from outside the method's own catch.
 */
@Slf4j
@Service
public class UserActivityLogService {

    /** The actor recorded when nobody is signed in (password reset links, unsubscribe links). */
    public static final String ANONYMOUS = "anonymous";

    static final int MAX_SUMMARY = 1000;
    static final int MAX_NAME = 512;
    static final int MAX_CONTEXT = 512;
    static final int MAX_TYPE = 128;
    static final int MAX_VERB = 64;
    static final int MAX_SHORT = 255;
    static final int MAX_CHANGES = 50;

    private final UserActivityLogRepository repository;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final ActivityRecordLookup recordLookup;
    private final TransactionTemplate newTransaction;

    public UserActivityLogService(UserActivityLogRepository repository, UserRepository userRepository,
                                  RoleRepository roleRepository, ApiKeyRepository apiKeyRepository,
                                  ActivityRecordLookup recordLookup, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.recordLookup = recordLookup;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Records the change described by {@code context}, made by {@code authentication}. The actor is
     * always the real user row named on the authentication — never the view of it under an assumed
     * role — and the assumed role, if any, is recorded by name as {@code viewingAs}.
     *
     * @param apiKeyId the id of the API key that authenticated the call, or null
     */
    public void record(ActivityContext context, Authentication authentication, UserActivityLog.Via via,
                       String apiKeyId, String ipAddress) {
        record(context, authentication, via, () -> apiKeyId == null ? null
                : apiKeyRepository.findById(apiKeyId).map(ApiKey::getName).orElse(null), ipAddress);
    }

    /**
     * Runs an action that no request handler carries — an MCP tool call — as one activity row of
     * its own, the way {@link ActivityLogInterceptor} runs a write request: the entity listener and
     * services fill in the context while {@code body} runs, and one row is written once it returns.
     * Nothing is written when {@code body} throws (the exception reaches the caller unchanged) or
     * {@linkplain ActivityContext#skip() skips} the row; a failure to write is logged and never
     * reaches the caller.
     *
     * <p>From {@code seed} it takes: {@code via}, {@code viaName} (stored as given — for MCP, the
     * tool's name), {@code verb}, {@code recordType} (the declared type, as a handler's
     * {@link LogActivity#type()}), {@code recordId} (the record the action names, as a path id),
     * {@code to} (the label of the field whose new value ends the summary, as
     * {@link LogActivity#to()}) and {@code ipAddress}. Its other fields are worked out as for a
     * request: the actor is the authentication in the {@link SecurityContextHolder} when
     * {@code body} returns — the real user, with any assumed role as {@code viewingAs} — and the
     * name, context and changes come from what {@code body} writes.
     */
    public <T> T runStandalone(ActivityEntry seed, Supplier<T> body) {
        return runStandalone(seed, () -> SecurityContextHolder.getContext().getAuthentication(), null, body);
    }

    /**
     * {@link #runStandalone(ActivityEntry, Supplier)} for an action that arrives with no request and
     * no security context — a comment posted by replying to an email: the actor is {@code actor},
     * given rather than read from the {@link SecurityContextHolder} (which is left untouched), and the
     * summary ends on {@code how} it was made, as {@link #write(ActivityEntry, String)} — {@code
     * alice commented on vulnerability "SQL injection" on Acme Web / Q4 Pentest by email reply}.
     */
    public <T> T runStandalone(ActivityEntry seed, Authentication actor, String how, Supplier<T> body) {
        return runStandalone(seed, () -> actor, how, body);
    }

    private <T> T runStandalone(ActivityEntry seed, Supplier<Authentication> actor, String how, Supplier<T> body) {
        ActivityContext context = new ActivityContext(seed.recordType(), seed.verb(), seed.recordId(), seed.to());
        T result = ActivityContext.runWith(context, body);
        try {
            record(context, actor.get(), seed.via(), seed::viaName, seed.ipAddress(), how);
        } catch (Exception e) {
            log.error("Could not record a change in the user activity log", e);
        }
        return result;
    }

    private void record(ActivityContext context, Authentication authentication, UserActivityLog.Via via,
                        Supplier<String> viaNameOf, String ipAddress) {
        record(context, authentication, via, viaNameOf, ipAddress, null);
    }

    private void record(ActivityContext context, Authentication authentication, UserActivityLog.Via via,
                        Supplier<String> viaNameOf, String ipAddress, String how) {
        if (context == null || context.skipped()) return;
        try {
            String actorId = null;
            String actorUsername = ANONYMOUS;
            String viewingAs = null;
            if (authentication != null && authentication.isAuthenticated()
                    && !(authentication instanceof AnonymousAuthenticationToken)) {
                actorUsername = authentication.getName();
                actorId = userRepository.findByUsername(actorUsername).map(User::getId).orElse(null);
                viewingAs = AssumedRole.from(authentication)
                        .map(assumed -> roleRepository.findById(assumed.roleId()).map(Role::getName)
                                .orElse(assumed.roleId()))
                        .orElse(null);
            }
            String viaName = viaNameOf.get();
            recordLookup.nameFromId(context);
            write(new ActivityEntry(actorId, actorUsername, via, viaName, viewingAs, context.verb(),
                    context.recordType(), context.recordId(), context.recordName(), context.contextLine(),
                    context.changes(), ipAddress, context.namePrefix(), context.count(), context.to()), how);
        } catch (Exception e) {
            log.error("Could not record a change in the user activity log", e);
        }
    }

    /** Stores one row in its own transaction. Never throws. */
    public void write(ActivityEntry entry) {
        write(entry, null);
    }

    /**
     * {@link #write(ActivityEntry)}, with the summary ending on how the change was made when no
     * {@code via} says it — {@code alice created user "alice" through single sign-on}. Never throws.
     */
    public void write(ActivityEntry entry, String how) {
        try {
            String summary = summary(entry);
            if (how != null && !how.isBlank()) summary = summary + " " + how.strip();
            UserActivityLog row = UserActivityLog.builder()
                    .createdAt(LocalDateTime.now(ZoneOffset.UTC))
                    .actorId(truncate(entry.actorId(), MAX_SHORT))
                    .actorUsername(truncate(entry.actorUsername(), MAX_SHORT))
                    .via(entry.via())
                    .viaName(truncate(entry.viaName(), MAX_SHORT))
                    .viewingAs(truncate(entry.viewingAs(), MAX_SHORT))
                    .verb(truncate(entry.verb(), MAX_VERB))
                    .recordType(truncate(entry.recordType(), MAX_TYPE))
                    .recordId(truncate(entry.recordId(), MAX_SHORT))
                    .recordName(truncate(entry.recordName(), MAX_NAME))
                    .context(truncate(entry.context(), MAX_CONTEXT))
                    .summary(truncate(summary, MAX_SUMMARY))
                    .changes(capped(entry.changes()))
                    .ipAddress(truncate(entry.ipAddress(), ClientInfo.MAX_IP))
                    .build();
            newTransaction.executeWithoutResult(status -> repository.save(row));
        } catch (Exception e) {
            log.error("Could not record a change in the user activity log", e);
        }
    }

    /**
     * At most {@value #MAX_CHANGES} changes, the last saying how many more fields there were, and no
     * value longer than a collection's change text.
     */
    static List<FieldChange> capped(List<FieldChange> changes) {
        List<FieldChange> capped = new ArrayList<>();
        if (changes == null) return capped;
        for (FieldChange change : changes) {
            if (capped.size() == MAX_CHANGES) {
                int more = changes.size() - MAX_CHANGES;
                capped.add(new FieldChange("… and " + more + (more == 1 ? " more field" : " more fields"), null, null));
                break;
            }
            capped.add(new FieldChange(truncate(change.field(), MAX_SHORT),
                    ActivityRecordDescriptor.cut(change.before(), ActivityRecordDescriptor.MAX_COLLECTION),
                    ActivityRecordDescriptor.cut(change.after(), ActivityRecordDescriptor.MAX_COLLECTION)));
        }
        return capped;
    }

    /**
     * {@code <actor> <verb> <type>[ <prefix>][ "<name>"][ on <context>][ to <value>]}, or for a bulk
     * action {@code <actor> <verb> <count> <types>[ on <context>]}.
     */
    static String summary(ActivityEntry entry) {
        StringBuilder summary = new StringBuilder()
                .append(entry.actorUsername()).append(' ')
                .append(entry.verb()).append(' ');
        if (entry.count() != null) {
            summary.append(entry.count()).append(' ')
                    .append(entry.count() == 1 ? entry.recordType() : plural(entry.recordType()));
        } else {
            summary.append(entry.recordType());
            if (entry.recordName() != null && !entry.recordName().isBlank()) {
                if (entry.namePrefix() != null) summary.append(' ').append(entry.namePrefix());
                summary.append(" \"").append(entry.recordName()).append('"');
            }
        }
        if (entry.context() != null && !entry.context().isBlank()) {
            summary.append(" on ").append(entry.context());
        }
        if (entry.to() != null && !entry.to().isBlank()) {
            summary.append(" to ").append(entry.to());
        }
        return summary.toString();
    }

    /** {@code vulnerability} → {@code vulnerabilities}, {@code API key} → {@code API keys}. */
    static String plural(String noun) {
        if (noun == null || noun.isEmpty()) return noun;
        if (noun.endsWith("y") && noun.length() > 1 && "aeiou".indexOf(noun.charAt(noun.length() - 2)) < 0) {
            return noun.substring(0, noun.length() - 1) + "ies";
        }
        if (noun.endsWith("s") || noun.endsWith("x") || noun.endsWith("ch") || noun.endsWith("sh")) return noun + "es";
        return noun + "s";
    }

    /** Rows matching the filters, in the pageable's order. Every filter is optional. */
    public Page<UserActivityLog> find(LocalDateTime from, LocalDateTime to, String username, String recordType,
                                      String q, Pageable pageable) {
        return repository.findAll(filter(from, to, username, recordType, q), pageable);
    }

    /** Every record type present, sorted — the choices for the record type filter. */
    public List<String> recordTypes() {
        return repository.findRecordTypes();
    }

    private static Specification<UserActivityLog> filter(LocalDateTime from, LocalDateTime to, String username,
                                                         String recordType, String q) {
        return (root, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
            if (from != null) all.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            if (to != null) all.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            if (recordType != null && !recordType.isBlank()) all.add(cb.equal(root.get("recordType"), recordType));
            if (username != null && !username.isBlank()) {
                all.add(cb.like(cb.lower(root.get("actorUsername")), contains(username), '\\'));
            }
            if (q != null && !q.isBlank()) {
                all.add(cb.like(cb.lower(root.get("summary")), contains(q), '\\'));
            }
            return cb.and(all.toArray(new Predicate[0]));
        };
    }

    private static String contains(String value) {
        return "%" + value.trim().toLowerCase()
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static String truncate(String value, int max) {
        return ClientInfo.truncate(value, max);
    }
}
