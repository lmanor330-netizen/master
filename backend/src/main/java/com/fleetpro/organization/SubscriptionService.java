package com.fleetpro.organization;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.fleetpro.common.ConflictException;
import com.fleetpro.tenant.TenantContext;

/**
 * Plan limits and subscription state. Limits are checked on the server whenever a vehicle, user or GPS device is
 * added; an organization without a plan has no limits. Nothing here charges money: the platform administrator records
 * the subscription status and dates.
 */
@Service
public class SubscriptionService {

    public static final Set<String> STATUSES = Set.of("NONE", "TRIAL", "ACTIVE", "PAST_DUE", "CANCELLED");

    public enum Resource {
        VEHICLES("vehicles"), USERS("users"), GPS_DEVICES("GPS devices");

        final String label;

        Resource(String label) {
            this.label = label;
        }
    }

    public record Usage(long vehicles, long users, long gpsDevices) {
    }

    public record PlanView(Long id, String name, String description, Integer maxVehicles, Integer maxUsers,
            Integer maxGpsDevices, BigDecimal priceAmount, String priceCurrency, String billingPeriod, boolean active,
            long organizations) {
    }

    /** What an organization sees about its own subscription. */
    public record SubscriptionView(PlanView plan, String status, LocalDate trialEndsOn, LocalDate paidUntil,
            String billingNote, Usage usage, String warning) {
    }

    private final JdbcTemplate jdbc;
    private final OrganizationRepository organizations;
    private final SubscriptionPlanRepository plans;

    public SubscriptionService(JdbcTemplate jdbc, OrganizationRepository organizations,
            SubscriptionPlanRepository plans) {
        this.jdbc = jdbc;
        this.organizations = organizations;
        this.plans = plans;
    }

    /** Counted directly in the database so it works for any organization (platform view) without tenant filters. */
    public Usage usage(long organizationId) {
        return new Usage(
                count("SELECT COUNT(*) FROM vehicle WHERE organization_id = ? AND archived = FALSE", organizationId),
                count("SELECT COUNT(*) FROM app_user WHERE organization_id = ? AND enabled = TRUE", organizationId),
                count("SELECT COUNT(*) FROM gps_device WHERE organization_id = ? AND archived_at IS NULL "
                        + "AND registration_status <> 'DISCOVERED'", organizationId));
    }

    private long count(String sql, long organizationId) {
        Long n = jdbc.queryForObject(sql, Long.class, organizationId);
        return n == null ? 0 : n;
    }

    /** Throws 409 when adding {@code adding} more of the resource would exceed the session organization's plan. */
    public void checkCanAdd(Resource resource, int adding) {
        checkCanAdd(TenantContext.require(), resource, adding);
    }

    public void checkCanAdd(long organizationId, Resource resource, int adding) {
        Organization org = organizations.findById(organizationId).orElse(null);
        if (org == null || org.getPlanId() == null || adding <= 0) {
            return;
        }
        SubscriptionPlan plan = plans.findById(org.getPlanId()).orElse(null);
        if (plan == null) {
            return;
        }
        Integer max = switch (resource) {
            case VEHICLES -> plan.getMaxVehicles();
            case USERS -> plan.getMaxUsers();
            case GPS_DEVICES -> plan.getMaxGpsDevices();
        };
        if (max == null) {
            return;
        }
        Usage u = usage(organizationId);
        long current = switch (resource) {
            case VEHICLES -> u.vehicles();
            case USERS -> u.users();
            case GPS_DEVICES -> u.gpsDevices();
        };
        if (current + adding > max) {
            throw new ConflictException("Your plan \"" + plan.getName() + "\" allows " + max + " " + resource.label
                    + " and " + current + " are in use. Archive unused " + resource.label
                    + " or ask the platform administrator to change the plan.");
        }
    }

    public PlanView view(SubscriptionPlan p) {
        Long n = p.getId() == null ? 0L
                : jdbc.queryForObject("SELECT COUNT(*) FROM organization WHERE plan_id = ?", Long.class, p.getId());
        return new PlanView(p.getId(), p.getName(), p.getDescription(), p.getMaxVehicles(), p.getMaxUsers(),
                p.getMaxGpsDevices(), p.getPriceAmount(), p.getPriceCurrency(), p.getBillingPeriod(), p.isActive(),
                n == null ? 0 : n);
    }

    public SubscriptionView subscription(Organization org) {
        PlanView plan = org.getPlanId() == null ? null : plans.findById(org.getPlanId()).map(this::view).orElse(null);
        return new SubscriptionView(plan, org.getSubscriptionStatus(), org.getTrialEndsOn(), org.getPaidUntil(),
                org.getBillingNote(), usage(org.getId()), warning(org, LocalDate.now()));
    }

    /** A short notice for the organization's administrators, or null. Never blocks access to existing data. */
    static String warning(Organization org, LocalDate today) {
        String status = org.getSubscriptionStatus();
        if ("TRIAL".equals(status) && org.getTrialEndsOn() != null) {
            long days = java.time.temporal.ChronoUnit.DAYS.between(today, org.getTrialEndsOn());
            if (org.getTrialEndsOn().isBefore(today)) {
                return "Your trial ended on " + org.getTrialEndsOn() + ". Contact the platform administrator.";
            }
            if (days <= 7) {
                return "Your trial ends on " + org.getTrialEndsOn() + ".";
            }
        }
        if ("ACTIVE".equals(status) && org.getPaidUntil() != null && org.getPaidUntil().isBefore(today)) {
            return "Your subscription was paid until " + org.getPaidUntil() + ". Contact the platform administrator.";
        }
        if ("PAST_DUE".equals(status)) {
            return "Your subscription payment is overdue. Contact the platform administrator.";
        }
        if ("CANCELLED".equals(status)) {
            return "Your subscription is cancelled. Your data is kept; contact the platform administrator.";
        }
        return null;
    }
}
