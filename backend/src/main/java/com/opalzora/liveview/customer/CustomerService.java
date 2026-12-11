package com.opalzora.liveview.customer;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.auth.PasswordPolicy;
import com.opalzora.liveview.camera.stream.StreamRevocationService;
import com.opalzora.liveview.auth.idp.IdentityProvider;
import com.opalzora.liveview.auth.idp.IdpException;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.common.ErrorCode;
import com.opalzora.liveview.customer.CustomerDtos.Customer;
import com.opalzora.liveview.customer.CustomerDtos.CustomerWithPassword;
import com.opalzora.liveview.customer.CustomerDtos.Page;
import com.opalzora.liveview.customer.CustomerDtos.StatusResult;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.security.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CustomerService {

    private static final Logger log = LoggerFactory.getLogger(CustomerService.class);

    private final CustomerRepository customers;
    private final IdentityProvider idp;
    private final AuditService audit;
    private final RateLimiter rateLimiter;
    private final Clock clock;
    private final StreamRevocationService streams;
    private final TransactionTemplate passwordResetTransaction;
    private final BCryptPasswordEncoder passwordVerifier = new BCryptPasswordEncoder();

    public CustomerService(CustomerRepository customers, IdentityProvider idp, AuditService audit, RateLimiter rateLimiter, Clock clock,
                           StreamRevocationService streams, PlatformTransactionManager transactions) {
        this.customers = customers;
        this.idp = idp;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
        this.streams = streams;
        this.passwordResetTransaction = new TransactionTemplate(transactions);
    }

    public Page list(String q, int page, int size) {
        String query = q == null || q.isBlank() ? null : q.strip();
        return new Page(customers.list(query, size, page * size), customers.count(query), page, size);
    }

    public Customer get(UUID id) {
        return customers.find(id).orElseThrow(ApiException::notFound);
    }

    public Customer create(CustomerDtos.CreateRequest req, LiveViewPrincipal admin, String ip) {
        rateLimiter.check("admin-customer-create:" + admin.id(), 60, Duration.ofMinutes(15));
        String email = req.email().toLowerCase(Locale.ROOT);
        if (customers.emailExists(email)) throw ApiException.conflict("email", "A customer with this email already exists.");

        // The customer's temporary password is a local setup credential. The identity account starts
        // with a separate random password that is never shared or used for sign-in.
        String temporaryPassword = req.temporaryPassword();
        String passwordProblem = PasswordPolicy.check(null, temporaryPassword).get("newPassword");
        if (passwordProblem != null) throw ApiException.validation(Map.of("temporaryPassword", passwordProblem));
        String temporaryVerifier = passwordVerifier.encode(temporaryPassword);

        UUID id;
        try {
            id = idp.createUser(email, "Lv1!" + UUID.randomUUID());
        } catch (IdpException e) {
            if (e.kind() == IdpException.Kind.EMAIL_EXISTS) throw ApiException.conflict("email", "A customer with this email already exists.");
            if (e.kind() == IdpException.Kind.WEAK_PASSWORD) {
                throw ApiException.validation("temporaryPassword", "This password is not allowed. Please choose a stronger one.");
            }
            throw ApiException.unavailable();
        } catch (RuntimeException ignored) {
            log.error("Unexpected identity provider failure during customer creation");
            throw ApiException.unavailable();
        }
        try {
            customers.insert(id, req.fullName(), email, req.phone(), temporaryVerifier);
        } catch (RuntimeException e) {
            // Undo the half-finished creation so no orphan sign-in account is left behind.
            boolean removed;
            try {
                removed = idp.deleteUser(id);
            } catch (RuntimeException ignored) {
                removed = false;
            }
            log.error("Customer profile insert failed (identity user {} removed: {})", id, removed);
            if (e instanceof DuplicateKeyException) {
                throw ApiException.conflict("email", "A customer with this email already exists.");
            }
            throw new ApiException(ErrorCode.SERVER);
        }
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CUSTOMER_CREATED, "customer", id.toString(), null,
                Map.of(), ip));
        return get(id);
    }

    public Customer update(UUID id, CustomerDtos.UpdateRequest req, LiveViewPrincipal admin, String ip) {
        if (!customers.update(id, req.fullName(), req.phone())) throw ApiException.notFound();
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CUSTOMER_UPDATED, "customer", id.toString(), null,
                Map.of(), ip));
        return get(id);
    }

    /**
     * Deactivation ends access immediately in this app (profile check on every request plus a token cut-off)
     * and asks the identity provider to block new sign-ins and refreshes. If that request fails the customer is
     * still deactivated here, and the response says the provider was not updated.
     */
    public StatusResult setActive(UUID id, boolean active, LiveViewPrincipal admin, String ip) {
        Customer current = get(id);
        boolean providerSynced;
        if (active) {
            // Unblock first: if the provider cannot be reached, change nothing rather than leave an account half-active.
            if (!idp.setBanned(id, false)) throw ApiException.unavailable();
            customers.setActive(id, true, null);
            providerSynced = true;
        } else {
            customers.setActive(id, false, CustomerRepository.utc(clock.instant().truncatedTo(ChronoUnit.SECONDS)));
            streams.revokeUser(id, "CUSTOMER_DEACTIVATED"); // live views end now, not when a token would have expired
            providerSynced = idp.setBanned(id, true);
            if (!providerSynced) log.warn("Customer {} deactivated here, but the identity provider did not confirm the block", id);
        }
        if (current.active() != active || !providerSynced) {
            audit.record(new AuditService.Entry(admin.id(), admin.role(),
                    active ? AuditAction.CUSTOMER_REACTIVATED : AuditAction.CUSTOMER_DEACTIVATED, "customer", id.toString(), null,
                    Map.of("providerSynced", providerSynced), ip));
        }
        return new StatusResult(get(id), providerSynced);
    }

    /**
     * A customer with any project cannot be deleted (the database enforces this too): reassign or remove their
     * projects first. Deletion is permanent and, unlike deactivation, cannot be undone.
     */
    public void delete(UUID id, LiveViewPrincipal admin, String ip) {
        Customer current = get(id);
        if (current.projectCount() > 0) {
            throw ApiException.conflict(null, "This customer still has projects assigned. Remove or reassign them before deleting the account.");
        }
        streams.revokeUser(id, "CUSTOMER_DELETED");
        boolean idpRemoved;
        try {
            idpRemoved = idp.deleteUser(id);
        } catch (RuntimeException ignored) {
            idpRemoved = false;
        }
        if (!customers.delete(id)) throw ApiException.notFound();
        if (!idpRemoved) log.warn("Customer {} deleted here, but the identity provider did not confirm removal", id);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CUSTOMER_DELETED, "customer", id.toString(), null,
                Map.of("providerSynced", idpRemoved), ip));
    }

    public CustomerWithPassword resetPassword(UUID id, LiveViewPrincipal admin, String ip) {
        rateLimiter.check("admin-customer-reset:" + admin.id(), 60, Duration.ofMinutes(15));
        String temporaryPassword = TemporaryPassword.generate();
        passwordResetTransaction.executeWithoutResult(status -> {
            CustomerRepository.PasswordResetState reset = customers.lockForPasswordReset(id).orElseThrow(ApiException::notFound);
            if (reset.setupReserved()) {
                throw ApiException.conflict(null, "The customer must resume their first-time account setup before you can reset the password.");
            }
            if (reset.pendingSetup()) {
                if (!customers.replaceTemporarySetupPassword(id, passwordVerifier.encode(temporaryPassword))) {
                    throw ApiException.unavailable();
                }
                return;
            }
            try {
                idp.setPassword(id, temporaryPassword);
            } catch (RuntimeException ignored) {
                throw ApiException.unavailable();
            }
            customers.markTemporaryPassword(id, CustomerRepository.utc(clock.instant().truncatedTo(ChronoUnit.SECONDS)));
        });
        streams.revokeUser(id, "PASSWORD_RESET");
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CUSTOMER_PASSWORD_RESET, "customer", id.toString(), null,
                Map.of(), ip));
        return new CustomerWithPassword(get(id), temporaryPassword);
    }
}
