package com.fleetpro.settings;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AppSettingRepository extends JpaRepository<AppSetting, Long> {

    /** The setting of the current organization (tenant filter applies). */
    java.util.Optional<AppSetting> findByKey(String key);

    void deleteByKey(String key);
}
