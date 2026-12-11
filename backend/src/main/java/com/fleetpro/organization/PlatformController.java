package com.fleetpro.organization;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.audit.AuditService;
import com.fleetpro.auth.AccountTokenService;
import com.fleetpro.auth.AppUser;
import com.fleetpro.auth.AppUserRepository;
import com.fleetpro.auth.Role;
import com.fleetpro.auth.UserService;
import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.ConflictException;
import com.fleetpro.common.NotFoundException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Platform administration (PLATFORM_ADMIN only, enforced in SecurityConfig): customer organizations and the plans
 * they are on. No payments are taken here; the subscription status and dates are recorded by the administrator.
 */
@RestController
@RequestMapping("/api/platform")
@Transactional
public class PlatformController {

    private static final Set<String> PERIODS = Set.of("MONTHLY", "QUARTERLY", "YEARLY");

    public record OrganizationRow(Long id, String name, String status, String contactName, String contactEmail,
            String contactPhone, Long planId, String planName, String subscriptionStatus, LocalDate trialEndsOn,
            LocalDate paidUntil, String billingNote, SubscriptionService.Usage usage, String warning,
            java.time.OffsetDateTime createdAt) {
    }

    public record OrganizationChange(@Size(max = 120) String name, @Size(max = 150) String contactName,
            @Size(max = 150) String contactEmail, @Size(max = 30) String contactPhone, @Size(max = 300) String address,
            @Size(max = 20) String gstin, String status, Long planId, String subscriptionStatus,
            LocalDate trialEndsOn, LocalDate paidUntil, @Size(max = 300) String billingNote) {
    }

    /** A new organization and its first administrator, who is invited (chooses their own password). */
    public record NewOrganization(@NotBlank @Size(max = 120) String name, @Size(max = 150) String contactName,
            @Size(max = 150) String contactEmail, @Size(max = 30) String contactPhone, Long planId,
            String subscriptionStatus, LocalDate trialEndsOn, @NotBlank @Size(max = 100) String adminUsername,
            @Size(max = 150) String adminFullName, @Size(max = 150) String adminEmail) {
    }

    public record CreatedOrganization(OrganizationRow organization, String adminUsername,
            AccountTokenService.IssuedLink invitation) {
    }

    public record PlanChange(@NotBlank @Size(max = 60) String name, @Size(max = 300) String description,
            Integer maxVehicles, Integer maxUsers, Integer maxGpsDevices, BigDecimal priceAmount,
            @Size(max = 3) String priceCurrency, String billingPeriod, Boolean active) {
    }

    private final OrganizationRepository organizations;
    private final SubscriptionPlanRepository plans;
    private final SubscriptionService subscriptions;
    private final UserService userService;
    private final AppUserRepository users;
    private final AccountTokenService tokens;
    private final AuditService audit;

    public PlatformController(OrganizationRepository organizations, SubscriptionPlanRepository plans,
            SubscriptionService subscriptions, UserService userService, AppUserRepository users,
            AccountTokenService tokens, AuditService audit) {
        this.organizations = organizations;
        this.plans = plans;
        this.subscriptions = subscriptions;
        this.userService = userService;
        this.users = users;
        this.tokens = tokens;
        this.audit = audit;
    }

    // Organizations -------------------------------------------------------------------------------------------

    @GetMapping("/organizations")
    @Transactional(readOnly = true)
    public List<OrganizationRow> organizations() {
        Map<Long, String> planNames = planNames();
        return organizations.findAllByOrderByNameAsc().stream().map(o -> row(o, planNames)).toList();
    }

    @PostMapping("/organizations")
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedOrganization create(@Valid @RequestBody NewOrganization body, Authentication auth) {
        String name = body.name().trim();
        if (organizations.existsByNameIgnoreCase(name)) {
            throw new ConflictException("An organization with this name already exists");
        }
        Organization o = new Organization(name);
        OrganizationController.apply(o, new OrganizationController.ProfileChange(null, body.contactName(),
                body.contactEmail(), body.contactPhone(), null, null), organizations);
        applySubscription(o, body.planId(), body.subscriptionStatus() == null ? "TRIAL" : body.subscriptionStatus(),
                body.trialEndsOn(), null, null);
        o = organizations.saveAndFlush(o);
        AppUser admin = userService.createIn(o.getId(), body.adminUsername(), body.adminFullName(),
                body.adminEmail(), Role.ADMIN, null, auth.getName());
        AccountTokenService.IssuedLink invitation = tokens.issue(admin, AccountTokenService.Purpose.INVITE,
                auth.getName());
        audit.record(o.getId(), auth.getName(), "ORGANIZATION_CREATE", "Organization", o.getId(),
                "Organization " + o.getName() + " created", null);
        return new CreatedOrganization(row(o, planNames()), admin.getUsername(), invitation);
    }

    @PutMapping("/organizations/{id}")
    public OrganizationRow update(@PathVariable long id, @Valid @RequestBody OrganizationChange body,
            Authentication auth) {
        Organization o = organizations.findById(id).orElseThrow(() -> new NotFoundException("Organization", id));
        OrganizationController.apply(o, new OrganizationController.ProfileChange(body.name(), body.contactName(),
                body.contactEmail(), body.contactPhone(), body.address() == null ? o.getAddress() : body.address(),
                body.gstin() == null ? o.getGstin() : body.gstin()), organizations);
        StringBuilder changes = new StringBuilder();
        if (body.status() != null && !body.status().equals(o.getStatus())) {
            if (!Organization.ACTIVE.equals(body.status()) && !Organization.SUSPENDED.equals(body.status())) {
                throw new BadRequestException("Status must be ACTIVE or SUSPENDED");
            }
            AppUser me = users.findByUsernameIgnoreCase(auth.getName()).orElseThrow();
            if (Organization.SUSPENDED.equals(body.status()) && me.getOrganizationId() == id) {
                throw new ConflictException("You cannot suspend your own organization");
            }
            o.setStatus(body.status());
            changes.append("status ").append(body.status());
        }
        String before = o.getPlanId() + "/" + o.getSubscriptionStatus() + "/" + o.getTrialEndsOn() + "/"
                + o.getPaidUntil();
        applySubscription(o, body.planId(), body.subscriptionStatus(), body.trialEndsOn(), body.paidUntil(),
                body.billingNote());
        String after = o.getPlanId() + "/" + o.getSubscriptionStatus() + "/" + o.getTrialEndsOn() + "/"
                + o.getPaidUntil();
        if (!before.equals(after)) {
            changes.append(changes.length() > 0 ? "; " : "").append("subscription ").append(after);
        }
        audit.record(o.getId(), auth.getName(), "ORGANIZATION_UPDATE", "Organization", o.getId(),
                "Organization " + o.getName() + " updated by the platform administrator",
                changes.length() == 0 ? null : changes.toString());
        return row(o, planNames());
    }

    private void applySubscription(Organization o, Long planId, String status, LocalDate trialEndsOn,
            LocalDate paidUntil, String note) {
        if (planId != null) {
            if (planId <= 0) {
                o.setPlanId(null);
            } else {
                SubscriptionPlan p = plans.findById(planId).orElseThrow(() -> new BadRequestException("Unknown plan"));
                if (!p.isActive() && !planId.equals(o.getPlanId())) {
                    throw new BadRequestException("Plan \"" + p.getName() + "\" is no longer offered");
                }
                o.setPlanId(planId);
            }
        }
        if (status != null) {
            String s = status.trim().toUpperCase(Locale.ROOT);
            if (!SubscriptionService.STATUSES.contains(s)) {
                throw new BadRequestException("Unknown subscription status");
            }
            o.setSubscriptionStatus(s);
        }
        o.setTrialEndsOn(trialEndsOn);
        o.setPaidUntil(paidUntil);
        o.setBillingNote(OrganizationController.clean(note));
    }

    private OrganizationRow row(Organization o, Map<Long, String> planNames) {
        return new OrganizationRow(o.getId(), o.getName(), o.getStatus(), o.getContactName(), o.getContactEmail(),
                o.getContactPhone(), o.getPlanId(), o.getPlanId() == null ? null : planNames.get(o.getPlanId()),
                o.getSubscriptionStatus(), o.getTrialEndsOn(), o.getPaidUntil(), o.getBillingNote(),
                subscriptions.usage(o.getId()), SubscriptionService.warning(o, LocalDate.now()), o.getCreatedAt());
    }

    private Map<Long, String> planNames() {
        Map<Long, String> m = new java.util.HashMap<>();
        plans.findAll().forEach(p -> m.put(p.getId(), p.getName()));
        return m;
    }

    // Plans ---------------------------------------------------------------------------------------------------

    @GetMapping("/plans")
    @Transactional(readOnly = true)
    public List<SubscriptionService.PlanView> plans() {
        return plans.findAllByOrderByNameAsc().stream().map(subscriptions::view).toList();
    }

    @PostMapping("/plans")
    @ResponseStatus(HttpStatus.CREATED)
    public SubscriptionService.PlanView createPlan(@Valid @RequestBody PlanChange body) {
        if (plans.existsByNameIgnoreCase(body.name().trim())) {
            throw new ConflictException("A plan with this name already exists");
        }
        SubscriptionPlan p = new SubscriptionPlan(body.name().trim());
        applyPlan(p, body);
        p = plans.saveAndFlush(p);
        audit.record("PLAN_CREATE", "SubscriptionPlan", p.getId(), "Plan " + p.getName() + " created", null);
        return subscriptions.view(p);
    }

    @PutMapping("/plans/{id}")
    public SubscriptionService.PlanView updatePlan(@PathVariable long id, @Valid @RequestBody PlanChange body) {
        SubscriptionPlan p = plans.findById(id).orElseThrow(() -> new NotFoundException("Plan", id));
        if (plans.existsByNameIgnoreCaseAndIdNot(body.name().trim(), id)) {
            throw new ConflictException("A plan with this name already exists");
        }
        p.setName(body.name().trim());
        applyPlan(p, body);
        audit.record("PLAN_UPDATE", "SubscriptionPlan", p.getId(), "Plan " + p.getName() + " updated", null);
        return subscriptions.view(p);
    }

    /** Only a plan no organization uses can be deleted; otherwise mark it inactive. */
    @DeleteMapping("/plans/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletePlan(@PathVariable long id) {
        SubscriptionPlan p = plans.findById(id).orElseThrow(() -> new NotFoundException("Plan", id));
        if (subscriptions.view(p).organizations() > 0) {
            throw new ConflictException("Organizations use this plan. Mark it as not offered instead.");
        }
        plans.delete(p);
        audit.record("PLAN_DELETE", "SubscriptionPlan", id, "Plan " + p.getName() + " deleted", null);
    }

    private static void applyPlan(SubscriptionPlan p, PlanChange body) {
        p.setDescription(OrganizationController.clean(body.description()));
        p.setMaxVehicles(limit(body.maxVehicles(), "vehicles"));
        p.setMaxUsers(limit(body.maxUsers(), "users"));
        p.setMaxGpsDevices(limit(body.maxGpsDevices(), "GPS devices"));
        if (body.priceAmount() != null && (body.priceAmount().signum() < 0
                || body.priceAmount().compareTo(new BigDecimal("100000000")) >= 0)) {
            throw new BadRequestException("Price must be between 0 and 99,999,999.99");
        }
        p.setPriceAmount(body.priceAmount());
        String currency = OrganizationController.clean(body.priceCurrency());
        if (currency != null && !currency.matches("[A-Za-z]{3}")) {
            throw new BadRequestException("Currency must be a 3-letter code such as INR");
        }
        p.setPriceCurrency(currency == null ? null : currency.toUpperCase(Locale.ROOT));
        String period = OrganizationController.clean(body.billingPeriod());
        if (period != null && !PERIODS.contains(period.toUpperCase(Locale.ROOT))) {
            throw new BadRequestException("Billing period must be MONTHLY, QUARTERLY or YEARLY");
        }
        p.setBillingPeriod(period == null ? null : period.toUpperCase(Locale.ROOT));
        if (body.active() != null) {
            p.setActive(body.active());
        }
    }

    private static Integer limit(Integer value, String what) {
        if (value == null) {
            return null;
        }
        if (value < 1 || value > 1_000_000) {
            throw new BadRequestException("Maximum " + what + " must be between 1 and 1,000,000 (blank = unlimited)");
        }
        return value;
    }
}
