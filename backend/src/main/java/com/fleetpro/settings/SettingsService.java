package com.fleetpro.settings;

import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;

/** Non-secret application settings: currency, demo GPS mode and appearance (company name, accent colour). */
@Service
@Transactional
public class SettingsService {

    static final String CURRENCY = "general.currency";
    static final String DEMO_MODE = "general.demoMode";
    static final String COMPANY_NAME = "appearance.companyName";
    static final String ACCENT_COLOR = "appearance.accentColor";
    static final String DEFAULT_CURRENCY = "INR";
    static final String DEFAULT_ACCENT = "#2563EB";
    private static final Pattern HEX_COLOR = Pattern.compile("#[0-9A-F]{6}");
    private static final Pattern CURRENCY_CODE = Pattern.compile("[A-Z]{3}");

    private final AppSettingRepository repository;
    private final com.fleetpro.audit.AuditService audit;

    public SettingsService(AppSettingRepository repository, com.fleetpro.audit.AuditService audit) {
        this.repository = repository;
        this.audit = audit;
    }

    /** {@code companyName} may be null (only "FleetPro" is shown); {@code accentColor} is {@code #RRGGBB}. */
    public record GeneralSettings(String currency, boolean demoMode, String companyName, String accentColor) {
    }

    @Transactional(readOnly = true)
    public GeneralSettings general() {
        return new GeneralSettings(get(CURRENCY).orElse(DEFAULT_CURRENCY),
                Boolean.parseBoolean(get(DEMO_MODE).orElse("false")), get(COMPANY_NAME).orElse(null),
                get(ACCENT_COLOR).orElse(DEFAULT_ACCENT));
    }

    public GeneralSettings updateGeneral(String currency, Boolean demoMode, String user) {
        return updateGeneral(currency, demoMode, null, null, user);
    }

    /** Null arguments leave a setting unchanged; an empty company name clears it. */
    public GeneralSettings updateGeneral(String currency, Boolean demoMode, String companyName, String accentColor,
            String user) {
        if (companyName != null) {
            String name = companyName.strip();
            if (name.length() > 60 || name.chars().anyMatch(Character::isISOControl)) {
                throw new BadRequestException("Company name must be at most 60 characters");
            }
            put(COMPANY_NAME, name, user);
        }
        if (accentColor != null) {
            String color = accentColor.trim().toUpperCase(java.util.Locale.ROOT);
            if (!HEX_COLOR.matcher(color).matches()) {
                throw new BadRequestException("Accent colour must be a hex colour such as #2563EB");
            }
            put(ACCENT_COLOR, color, user);
        }
        if (currency != null) {
            String code = currency.trim().toUpperCase(java.util.Locale.ROOT);
            if (!CURRENCY_CODE.matcher(code).matches()) {
                throw new BadRequestException("Currency must be a 3-letter ISO code, e.g. INR");
            }
            put(CURRENCY, code, user);
        }
        if (demoMode != null) {
            put(DEMO_MODE, demoMode.toString(), user);
        }
        return general();
    }

    @Transactional(readOnly = true)
    public Optional<String> get(String key) {
        return repository.findByKey(key).map(AppSetting::getValue).filter(v -> !v.isEmpty());
    }

    public void put(String key, String value, String user) {
        AppSetting setting = repository.findByKey(key).orElseGet(() -> new AppSetting(key));
        String before = setting.getValue();
        if (value != null && value.equals(before)) {
            return;
        }
        setting.update(value, user);
        repository.save(setting);
        // Secrets (stored encrypted) are recorded only as changed.
        audit.record("SETTING_UPDATE", "Setting", key, "Setting " + key + " updated",
                com.fleetpro.audit.AuditService.sensitive(key) ? "value changed"
                        : (before == null || before.isEmpty() ? "—" : before) + " → " + value);
    }

    public void delete(String key) {
        if (repository.findByKey(key).isPresent()) {
            repository.deleteByKey(key);
            audit.record("SETTING_DELETE", "Setting", key, "Setting " + key + " cleared", null);
        }
    }
}
