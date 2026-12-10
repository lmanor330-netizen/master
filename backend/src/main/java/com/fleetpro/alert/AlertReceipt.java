package com.fleetpro.alert;

import java.io.Serializable;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/** That one user has read one alert. Written with SQL by {@link AlertService}; mapped for queries only. */
@Entity
@Table(name = "alert_receipt")
@IdClass(AlertReceipt.Key.class)
public class AlertReceipt {

    public record Key(Long alertId, Long userId) implements Serializable {
        public Key() {
            this(null, null);
        }
    }

    @Id
    @Column(name = "alert_id")
    private Long alertId;

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "read_at", nullable = false)
    private OffsetDateTime readAt;

    protected AlertReceipt() {
    }
}
