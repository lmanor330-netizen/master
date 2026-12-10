package com.fleetpro.fleet.maintenance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.common.PageResponse;
import com.fleetpro.common.Sorting;
import com.fleetpro.common.Specs;
import com.fleetpro.common.Text;
import com.fleetpro.fleet.Refs.VehicleRef;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleService;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Service
@Transactional
public class MaintenanceService {

    /** Client sort keys for the list endpoint, mapped to entity properties. */
    static final Map<String, String> SORTS = Map.of("id", "id", "vehicle", "vehicle.registrationNumber",
            "serviceType", "serviceType", "scheduledDate", "scheduledDate", "completedDate", "completedDate",
            "cost", "cost", "status", "status");

    /** A service is "due soon" when within this many kilometres of the next-service odometer. */
    static final BigDecimal DUE_SOON_KM = new BigDecimal("1000");

    private final MaintenanceRepository records;
    private final VehicleService vehicles;

    public MaintenanceService(MaintenanceRepository records, VehicleService vehicles) {
        this.records = records;
        this.vehicles = vehicles;
    }

    public record MaintenanceRequest(
            @NotNull Long vehicleId,
            @NotNull ServiceType serviceType,
            @Size(max = 500) String description,
            MaintenanceStatus status,
            LocalDate scheduledDate,
            LocalDate completedDate,
            @DecimalMin("0") BigDecimal odometerKm,
            @DecimalMin("0") BigDecimal cost,
            @Size(max = 150) String vendor,
            LocalDate nextServiceDate,
            @DecimalMin("0") BigDecimal nextServiceOdometer,
            @Size(max = 1000) String notes,
            @jakarta.validation.Valid Workshop workshop) {

        public MaintenanceRequest(Long vehicleId, ServiceType serviceType, String description, MaintenanceStatus status,
                LocalDate scheduledDate, LocalDate completedDate, BigDecimal odometerKm, BigDecimal cost, String vendor,
                LocalDate nextServiceDate, BigDecimal nextServiceOdometer, String notes) {
            this(vehicleId, serviceType, description, status, scheduledDate, completedDate, odometerKm, cost, vendor,
                    nextServiceDate, nextServiceOdometer, notes, null);
        }
    }

    /**
     * Workshop details and the service interval. With an interval, completing a service fills in the next due
     * date and odometer if they were left empty. Omitted in a request = unchanged.
     */
    public record Workshop(
            @Size(max = 2000) String parts,
            @DecimalMin("0") BigDecimal partsCost,
            @DecimalMin("0") BigDecimal labourCost,
            @Size(max = 60) String invoiceNumber,
            @DecimalMin("0") BigDecimal downtimeDays,
            @DecimalMin("0") BigDecimal intervalKm,
            @jakarta.validation.constraints.Min(0) Integer intervalDays) {

        static Workshop of(MaintenanceRecord m) {
            return new Workshop(m.getParts(), m.getPartsCost(), m.getLabourCost(), m.getInvoiceNumber(),
                    m.getDowntimeDays(), m.getIntervalKm(), m.getIntervalDays());
        }
    }

    public record MaintenanceResponse(long id, VehicleRef vehicle, ServiceType serviceType, String description,
            MaintenanceStatus status, LocalDate scheduledDate, LocalDate completedDate, BigDecimal odometerKm,
            BigDecimal cost, String vendor, LocalDate nextServiceDate, BigDecimal nextServiceOdometer, String notes,
            boolean overdue, Workshop workshop) {
    }

    /**
     * An upcoming or overdue service: either a SCHEDULED record, or the next service named on a vehicle's
     * latest completed record (only when no service is already scheduled for that vehicle).
     */
    public record UpcomingService(Long recordId, VehicleRef vehicle, ServiceType serviceType, LocalDate dueDate,
            BigDecimal dueOdometerKm, BigDecimal currentOdometerKm, boolean overdue, String source) {
    }

    @Transactional(readOnly = true)
    public PageResponse<MaintenanceResponse> list(String q, Long vehicleId, MaintenanceStatus status,
            ServiceType serviceType, LocalDate from, LocalDate to, Integer page, Integer size, String sort) {
        var spec = Specs.<MaintenanceRecord>all(Specs.search(q, "description", "vendor", "vehicle.registrationNumber"),
                Specs.equal("vehicle.id", vehicleId), Specs.equal("status", status),
                Specs.equal("serviceType", serviceType), serviceDateBetween(from, to));
        var order = Sorting.parse(sort, SORTS, Sort.by(Sort.Order.desc("id")));
        return PageResponse.of(records.findAll(spec, PageResponse.request(page, size, order)), MaintenanceService::toResponse);
    }

    private static org.springframework.data.jpa.domain.Specification<MaintenanceRecord> serviceDateBetween(
            LocalDate from, LocalDate to) {
        if (from == null && to == null) {
            return null;
        }
        return (root, cq, cb) -> {
            var date = cb.coalesce(root.<LocalDate>get("completedDate"), root.<LocalDate>get("scheduledDate"));
            if (from != null && to != null) {
                return cb.between(date, from, to);
            }
            return from != null ? cb.greaterThanOrEqualTo(date, from) : cb.lessThanOrEqualTo(date, to);
        };
    }

    @Transactional(readOnly = true)
    public List<UpcomingService> upcoming(int days) {
        LocalDate today = LocalDate.now();
        LocalDate horizon = today.plusDays(Math.max(0, Math.min(days, 365)));
        List<UpcomingService> result = new ArrayList<>();

        List<MaintenanceRecord> scheduled = records.findByStatus(MaintenanceStatus.SCHEDULED);
        Set<Long> vehiclesWithSchedule = scheduled.stream().map(m -> m.getVehicle().getId()).collect(Collectors.toSet());
        for (MaintenanceRecord m : scheduled) {
            if (m.getScheduledDate() == null || !m.getScheduledDate().isAfter(horizon)) {
                result.add(new UpcomingService(m.getId(), VehicleRef.of(m.getVehicle()), m.getServiceType(),
                        m.getScheduledDate(), m.getNextServiceOdometer(), m.getVehicle().getOdometerKm(),
                        m.getScheduledDate() != null && m.getScheduledDate().isBefore(today), "SCHEDULED"));
            }
        }
        for (MaintenanceRecord m : records.findLatestCompletedWithNextService()) {
            Vehicle v = m.getVehicle();
            if (vehiclesWithSchedule.contains(v.getId())) {
                continue;
            }
            boolean dateDue = m.getNextServiceDate() != null && !m.getNextServiceDate().isAfter(horizon);
            boolean kmDue = m.getNextServiceOdometer() != null && v.getOdometerKm() != null
                    && v.getOdometerKm().add(DUE_SOON_KM).compareTo(m.getNextServiceOdometer()) >= 0;
            if (dateDue || kmDue) {
                boolean overdue = (m.getNextServiceDate() != null && m.getNextServiceDate().isBefore(today))
                        || (m.getNextServiceOdometer() != null && v.getOdometerKm() != null
                                && v.getOdometerKm().compareTo(m.getNextServiceOdometer()) >= 0);
                result.add(new UpcomingService(null, VehicleRef.of(v), m.getServiceType(), m.getNextServiceDate(),
                        m.getNextServiceOdometer(), v.getOdometerKm(), overdue, "NEXT_SERVICE"));
            }
        }
        result.sort(Comparator.comparing(UpcomingService::overdue).reversed()
                .thenComparing(UpcomingService::dueDate, Comparator.nullsLast(Comparator.naturalOrder())));
        return result;
    }

    @Transactional(readOnly = true)
    public MaintenanceResponse get(long id) {
        return toResponse(require(id));
    }

    public MaintenanceResponse create(MaintenanceRequest request) {
        MaintenanceRecord record = new MaintenanceRecord();
        apply(record, request);
        return toResponse(records.save(record));
    }

    public MaintenanceResponse update(long id, MaintenanceRequest request) {
        MaintenanceRecord record = require(id);
        apply(record, request);
        return toResponse(record);
    }

    public void delete(long id) {
        records.delete(require(id));
    }

    private MaintenanceRecord require(long id) {
        return records.findById(id).orElseThrow(() -> new NotFoundException("Maintenance record", id));
    }

    private void apply(MaintenanceRecord m, MaintenanceRequest r) {
        Vehicle vehicle = vehicles.requireReference(r.vehicleId());
        MaintenanceStatus status = r.status() == null ? MaintenanceStatus.SCHEDULED : r.status();
        LocalDate completed = r.completedDate();
        if (status == MaintenanceStatus.COMPLETED && completed == null) {
            completed = LocalDate.now();
        }
        if (status == MaintenanceStatus.SCHEDULED && r.scheduledDate() == null) {
            throw new BadRequestException("Scheduled date is required for a scheduled service");
        }
        if (r.nextServiceOdometer() != null && r.odometerKm() != null
                && r.nextServiceOdometer().compareTo(r.odometerKm()) <= 0) {
            throw new BadRequestException("Next service odometer must be higher than the service odometer");
        }
        m.setVehicle(vehicle);
        m.setServiceType(r.serviceType());
        m.setDescription(Text.clean(r.description()));
        m.setStatus(status);
        m.setScheduledDate(r.scheduledDate());
        m.setCompletedDate(status == MaintenanceStatus.COMPLETED ? completed : r.completedDate());
        m.setOdometerKm(r.odometerKm());
        m.setCost(r.cost());
        m.setVendor(Text.clean(r.vendor()));
        m.setNextServiceDate(r.nextServiceDate());
        m.setNextServiceOdometer(r.nextServiceOdometer());
        m.setNotes(Text.clean(r.notes()));
        Workshop w = r.workshop();
        if (w != null) {
            m.setParts(Text.clean(w.parts()));
            m.setPartsCost(w.partsCost());
            m.setLabourCost(w.labourCost());
            m.setInvoiceNumber(Text.clean(w.invoiceNumber()));
            m.setDowntimeDays(w.downtimeDays());
            m.setIntervalKm(w.intervalKm());
            m.setIntervalDays(w.intervalDays());
            if (r.cost() == null && (w.partsCost() != null || w.labourCost() != null)) {
                m.setCost((w.partsCost() == null ? BigDecimal.ZERO : w.partsCost())
                        .add(w.labourCost() == null ? BigDecimal.ZERO : w.labourCost()));
            }
        }
        if (status == MaintenanceStatus.COMPLETED) {
            vehicle.advanceOdometer(r.odometerKm());
            // Next service from the interval, unless the user named it.
            if (m.getNextServiceDate() == null && m.getIntervalDays() != null && m.getIntervalDays() > 0
                    && m.getCompletedDate() != null) {
                m.setNextServiceDate(m.getCompletedDate().plusDays(m.getIntervalDays()));
            }
            if (m.getNextServiceOdometer() == null && m.getIntervalKm() != null && m.getIntervalKm().signum() > 0
                    && m.getOdometerKm() != null) {
                m.setNextServiceOdometer(m.getOdometerKm().add(m.getIntervalKm()));
            }
        }
    }

    static MaintenanceResponse toResponse(MaintenanceRecord m) {
        boolean overdue = m.getStatus() == MaintenanceStatus.SCHEDULED && m.getScheduledDate() != null
                && m.getScheduledDate().isBefore(LocalDate.now());
        return new MaintenanceResponse(m.getId(), VehicleRef.of(m.getVehicle()), m.getServiceType(), m.getDescription(),
                m.getStatus(), m.getScheduledDate(), m.getCompletedDate(), m.getOdometerKm(), m.getCost(), m.getVendor(),
                m.getNextServiceDate(), m.getNextServiceOdometer(), m.getNotes(), overdue, Workshop.of(m));
    }
}
