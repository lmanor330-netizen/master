package com.fleetpro.settings;

import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;

/** Non-secret application settings (currency, demo GPS mode). */
@Service
@Transactional
public class SettingsService {

    static final String CURRENCY = "general.currency";
    static final String DEMO_MODE = "general.demoMode";
    static final String DEFAULT_CURRENCY = "INR";
    private static final Pattern CURRENCY_CODE = Pattern.compile("[A-Z]{3}");

    private final AppSettingRepository repository;

    public SettingsService(AppSettingRepository repository) {
        this.repository = repository;
    }

    public record GeneralSettings(String currency, boolean demoMode) {
    }

    @Transactional(readOnly = true)
    public GeneralSettings general() {
        return new GeneralSettings(get(CURRENCY).orElse(DEFAULT_CURRENCY),
                Boolean.parseBoolean(get(DEMO_MODE).orElse("false")));
    }

    public GeneralSettings updateGeneral(String currency, Boolean demoMode, String user) {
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
        return repository.findById(key).map(AppSetting::getValue).filter(v -> !v.isEmpty());
    }

    public void put(String key, String value, String user) {
        AppSetting setting = repository.findById(key).orElseGet(() -> new AppSetting(key));
        setting.update(value, user);
        repository.save(setting);
    }

    public void delete(String key) {
        repository.deleteById(key);
    }
}
