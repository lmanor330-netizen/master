package com.fleetpro.organization;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.audit.AuditService;
import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.ConflictException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.settings.TraccarSettingsService;
import com.fleetpro.tenant.TenantContext;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

/**
 * The session organization's own profile, subscription and first-run checklist. Changing anything needs
 * SETTINGS_MANAGE (SecurityConfig); the subscription summary can be read by every member.
 */
@RestController
@RequestMapping("/api/organization")
@Transactional
public class OrganizationController {

    static final Pattern EMAIL = Pattern.compile("[^@\\s]{1,64}@[^@\\s]{1,150}\\.[^@\\s]{2,}");
    static final Pattern GSTIN = Pattern.compile("[0-9]{2}[A-Z0-9]{13}");

    public record Profile(Long id, String name, String status, String contactName, String contactEmail,
            String contactPhone, String address, String gstin, boolean onboardingCompleted) {
        static Profile of(Organization o) {
            return new Profile(o.getId(), o.getName(), o.getStatus(), o.getContactName(), o.getContactEmail(),
                    o.getContactPhone(), o.getAddress(), o.getGstin(), o.isOnboardingCompleted());
        }
    }

    public record ProfileChange(@Size(max = 120) String name, @Size(max = 150) String contactName,
            @Size(max = 150) String contactEmail, @Size(max = 30) String contactPhone, @Size(max = 300) String address,
            @Size(max = 20) String gstin) {
    }

    public record Step(String key, String title, String description, String link, boolean done, boolean optional) {
    }

    public record Checklist(List<Step> steps, int done, int total, boolean dismissed) {
    }

    private final OrganizationRepository organizations;
    private final SubscriptionService subscriptions;
    private final JdbcTemplate jdbc;
    private final TraccarSettingsService traccar;
    private final AuditService audit;

    public OrganizationController(OrganizationRepository organizations, SubscriptionService subscriptions,
            JdbcTemplate jdbc, TraccarSettingsService traccar, AuditService audit) {
        this.organizations = organizations;
        this.subscriptions = subscriptions;
        this.jdbc = jdbc;
        this.traccar = traccar;
        this.audit = audit;
    }

    private Organization current() {
        long id = TenantContext.require();
        return organizations.findById(id).orElseThrow(() -> new NotFoundException("Organization", id));
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Profile profile() {
        return Profile.of(current());
    }

    @PutMapping
    public Profile update(@Valid @RequestBody ProfileChange body) {
        Organization o = current();
        apply(o, body, organizations);
        audit.record("ORGANIZATION_UPDATE", "Organization", o.getId(), "Company profile updated", null);
        return Profile.of(o);
    }

    /** Shared with the platform administration. */
    static void apply(Organization o, ProfileChange body, OrganizationRepository organizations) {
        if (body.name() != null) {
            String name = body.name().trim();
            if (name.length() < 2) {
                throw new BadRequestException("Company name must have at least 2 characters");
            }
            if (!name.equalsIgnoreCase(o.getName()) && organizations.existsByNameIgnoreCase(name)) {
                throw new ConflictException("An organization with this name already exists");
            }
            o.setName(name);
        }
        o.setContactName(clean(body.contactName()));
        String email = clean(body.contactEmail());
        if (email != null && !EMAIL.matcher(email).matches()) {
            throw new BadRequestException("Enter a valid contact email");
        }
        o.setContactEmail(email == null ? null : email.toLowerCase(Locale.ROOT));
        o.setContactPhone(clean(body.contactPhone()));
        o.setAddress(clean(body.address()));
        String gstin = clean(body.gstin());
        if (gstin != null) {
            gstin = gstin.toUpperCase(Locale.ROOT);
            if (!GSTIN.matcher(gstin).matches()) {
                throw new BadRequestException("GSTIN must be 15 characters: 2 digits then 13 letters or digits");
            }
        }
        o.setGstin(gstin);
    }

    static String clean(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    @GetMapping("/subscription")
    @Transactional(readOnly = true)
    public SubscriptionService.SubscriptionView subscription() {
        return subscriptions.subscription(current());
    }

    /** First-run checklist, computed from the organization's real records. */
    @GetMapping("/onboarding")
    @Transactional(readOnly = true)
    public Checklist onboarding() {
        Organization o = current();
        long org = o.getId();
        List<Step> steps = new ArrayList<>();
        steps.add(new Step("company", "Complete the company profile", "Contact details and GSTIN for reports.",
                "#/settings?tab=company", o.getContactEmail() != null || o.getContactPhone() != null, false));
        steps.add(new Step("gps", "Connect your GPS server", "Traccar URL and account, tested from Settings.",
                "#/settings?tab=traccar", traccar.view().source() != TraccarSettingsService.Source.NONE, false));
        steps.add(new Step("vehicle", "Add your vehicles", "One by one or by CSV import.", "#/vehicles",
                count("SELECT COUNT(*) FROM vehicle WHERE organization_id = ? AND archived = FALSE", org) > 0, false));
        steps.add(new Step("device", "Connect a GPS device", "Phone app or tracker, linked to a vehicle.",
                "#/gps-connect", count("SELECT COUNT(*) FROM gps_device WHERE organization_id = ? AND archived_at IS "
                        + "NULL AND registration_status <> 'DISCOVERED'", org) > 0, false));
        steps.add(new Step("driver", "Add drivers", "With licence details for expiry reminders.", "#/drivers",
                count("SELECT COUNT(*) FROM driver WHERE organization_id = ?", org) > 0, false));
        steps.add(new Step("team", "Invite your team", "Managers, accountants and GPS operators.",
                "#/settings?tab=users", count("SELECT COUNT(*) FROM app_user WHERE organization_id = ?", org) > 1,
                true));
        steps.add(new Step("geofence", "Draw a geofence", "Depot, customer sites or restricted areas.",
                "#/geofences", count("SELECT COUNT(*) FROM geofence WHERE organization_id = ?", org) > 0, true));
        int done = (int) steps.stream().filter(Step::done).count();
        return new Checklist(steps, done, steps.size(), o.isOnboardingCompleted());
    }

    @PostMapping("/onboarding/dismiss")
    public Checklist dismiss() {
        Organization o = current();
        o.setOnboardingCompleted(true);
        audit.record("ONBOARDING_DISMISS", "Organization", o.getId(), "Getting-started checklist hidden", null);
        return onboarding();
    }

    private long count(String sql, long org) {
        Long n = jdbc.queryForObject(sql, Long.class, org);
        return n == null ? 0 : n;
    }
}
