package com.fleetpro.document;

import java.io.IOException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.fleetpro.audit.AuditServiceUser;
import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.common.PageResponse;
import com.fleetpro.common.Specs;
import com.fleetpro.common.Text;
import com.fleetpro.fleet.driver.Driver;
import com.fleetpro.fleet.driver.DriverRepository;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;

/** Vehicle and driver documents, their files, renewals and expiry reminders. */
@Service
@Transactional
public class DocumentService {

    /** Reminder window used by the dashboard and notifications. */
    public static final int DEFAULT_REMINDER_DAYS = 30;

    private final DocumentRepository documents;
    private final StoredFileRepository files;
    private final VehicleRepository vehicles;
    private final DriverRepository drivers;
    private final long maxFileBytes;

    public DocumentService(DocumentRepository documents, StoredFileRepository files, VehicleRepository vehicles,
            DriverRepository drivers, @Value("${fleetpro.documents.max-file-bytes:5242880}") long maxFileBytes) {
        this.documents = documents;
        this.files = files;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.maxFileBytes = maxFileBytes;
    }

    public record DocumentRequest(DocumentType documentType, Long vehicleId, Long driverId, String documentNumber,
            String issuer, LocalDate issueDate, LocalDate expiryDate, String notes) {
    }

    public record Owner(String kind, long id, String label) {
    }

    public record DocumentView(long id, DocumentType documentType, String typeLabel, Owner owner,
            String documentNumber, String issuer, LocalDate issueDate, LocalDate expiryDate, Long daysToExpiry,
            String expiryState, Document.Status status, String notes, boolean hasFile, String fileName,
            String contentType, Long sizeBytes, Long previousId, java.time.OffsetDateTime updatedAt) {
    }

    /** Something that expires: a document, or a licence / insurance date typed on a driver or vehicle record. */
    public record ExpiringItem(String source, Long documentId, String typeLabel, Owner owner, String number,
            LocalDate expiryDate, long daysToExpiry, String expiryState) {
    }

    @Transactional(readOnly = true)
    public PageResponse<DocumentView> list(String q, DocumentType type, Long vehicleId, Long driverId,
            Document.Status status, String expiry, Integer page, Integer size) {
        LocalDate today = LocalDate.now();
        Specification<Document> expirySpec = switch (expiry == null ? "" : expiry) {
            case "EXPIRED" -> (r, cq, cb) -> cb.lessThan(r.get("expiryDate"), today);
            case "DUE_SOON" -> (r, cq, cb) -> cb.between(r.get("expiryDate"), today,
                    today.plusDays(DEFAULT_REMINDER_DAYS));
            default -> null;
        };
        var spec = Specs.<Document>all(Specs.search(q, "documentNumber", "issuer", "notes", "fileName"),
                Specs.equal("documentType", type), Specs.equal("vehicle.id", vehicleId),
                Specs.equal("driver.id", driverId), Specs.equal("status", status == null ? Document.Status.ACTIVE
                        : status), expirySpec);
        return PageResponse.of(documents.findAll(spec, PageResponse.request(page, size,
                Sort.by(Sort.Order.asc("expiryDate"), Sort.Order.desc("id")))), DocumentService::view);
    }

    @Transactional(readOnly = true)
    public DocumentView get(long id) {
        return view(require(id));
    }

    public DocumentView create(DocumentRequest r, MultipartFile file) {
        Document d = new Document();
        apply(d, r);
        d = documents.saveAndFlush(d);
        if (file != null && !file.isEmpty()) {
            d.attach(store(file));
        }
        return view(d);
    }

    public DocumentView update(long id, DocumentRequest r) {
        Document d = require(id);
        apply(d, r);
        return view(d);
    }

    public DocumentView replaceFile(long id, MultipartFile file) {
        Document d = require(id);
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("Choose a file to upload");
        }
        Long old = d.getFileId();
        d.attach(store(file));
        if (old != null && !referencedElsewhere(old, d.getId())) {
            files.deleteById(old);
        }
        return view(d);
    }

    /**
     * Renews a document: a new ACTIVE document (same type and owner) with the new number, dates and file; the old
     * one becomes RENEWED and stays in the history.
     */
    public DocumentView renew(long id, DocumentRequest r, MultipartFile file) {
        Document old = require(id);
        if (old.getStatus() != Document.Status.ACTIVE) {
            throw new BadRequestException("Only the current document can be renewed");
        }
        if (r.expiryDate() == null) {
            throw new BadRequestException("Enter the new expiry date");
        }
        Document d = new Document();
        d.setDocumentType(old.getDocumentType());
        d.setVehicle(old.getVehicle());
        d.setDriver(old.getDriver());
        d.setDocumentNumber(r.documentNumber() == null || r.documentNumber().isBlank() ? old.getDocumentNumber()
                : Text.clean(r.documentNumber()));
        d.setIssuer(r.issuer() == null ? old.getIssuer() : Text.clean(r.issuer()));
        d.setIssueDate(r.issueDate());
        d.setExpiryDate(r.expiryDate());
        d.setNotes(Text.clean(r.notes()));
        d.setPreviousId(old.getId());
        checkDates(d);
        old.setStatus(Document.Status.RENEWED);
        d = documents.saveAndFlush(d);
        if (file != null && !file.isEmpty()) {
            d.attach(store(file));
        }
        return view(d);
    }

    /** The document and the ones it replaced, newest first. */
    @Transactional(readOnly = true)
    public List<DocumentView> history(long id) {
        Document d = require(id);
        while (true) { // walk forward to the newest
            var next = documents.findByPreviousId(d.getId());
            if (next.isEmpty()) {
                break;
            }
            d = next.get();
        }
        List<DocumentView> chain = new ArrayList<>();
        for (int guard = 0; d != null && guard < 100; guard++) {
            chain.add(view(d));
            d = d.getPreviousId() == null ? null : documents.findById(d.getPreviousId()).orElse(null);
        }
        return chain;
    }

    public void archive(long id) {
        require(id).setStatus(Document.Status.ARCHIVED);
    }

    @Transactional(readOnly = true)
    public StoredFile file(long id) {
        Document d = require(id);
        if (d.getFileId() == null) {
            throw new NotFoundException("Document file", id);
        }
        return files.findById(d.getFileId()).orElseThrow(() -> new NotFoundException("File", d.getFileId()));
    }

    /**
     * Everything expiring within {@code days} (and everything already expired): active documents, driver licence
     * dates and vehicle insurance / registration dates typed on the records. A date typed on a record is skipped when
     * an active document of the same kind exists for that owner, so nothing is listed twice.
     */
    @Transactional(readOnly = true)
    public List<ExpiringItem> expiring(int days) {
        LocalDate today = LocalDate.now();
        LocalDate until = today.plusDays(Math.max(0, Math.min(days, 366)));
        List<ExpiringItem> items = new ArrayList<>();
        java.util.Set<String> covered = new java.util.HashSet<>();
        for (Document d : documents.findAll(Specs.equal("status", Document.Status.ACTIVE))) {
            Owner o = owner(d);
            if (o != null) {
                covered.add(o.kind() + ":" + o.id() + ":" + d.getDocumentType());
            }
        }
        for (Document d : documents.activeExpiringBy(until)) {
            items.add(new ExpiringItem("DOCUMENT", d.getId(), d.getDocumentType().label(), owner(d),
                    d.getDocumentNumber(), d.getExpiryDate(), ChronoUnit.DAYS.between(today, d.getExpiryDate()),
                    state(d.getExpiryDate(), today)));
        }
        for (Driver dr : drivers.findAll()) {
            if (dr.getLicenceExpiry() != null && !dr.getLicenceExpiry().isAfter(until)
                    && !covered.contains("DRIVER:" + dr.getId() + ":LICENCE")) {
                items.add(new ExpiringItem("DRIVER_RECORD", null, DocumentType.LICENCE.label(),
                        new Owner("DRIVER", dr.getId(), dr.getName()), dr.getLicenceNumber(), dr.getLicenceExpiry(),
                        ChronoUnit.DAYS.between(today, dr.getLicenceExpiry()), state(dr.getLicenceExpiry(), today)));
            }
        }
        for (Vehicle v : vehicles.findAll()) {
            if (v.isArchived()) {
                continue;
            }
            Owner o = new Owner("VEHICLE", v.getId(), v.getRegistrationNumber());
            if (v.getInsuranceExpiry() != null && !v.getInsuranceExpiry().isAfter(until)
                    && !covered.contains("VEHICLE:" + v.getId() + ":INSURANCE")) {
                items.add(new ExpiringItem("VEHICLE_RECORD", null, DocumentType.INSURANCE.label(), o,
                        v.getInsurancePolicyNumber(), v.getInsuranceExpiry(),
                        ChronoUnit.DAYS.between(today, v.getInsuranceExpiry()), state(v.getInsuranceExpiry(), today)));
            }
            if (v.getRegistrationExpiry() != null && !v.getRegistrationExpiry().isAfter(until)
                    && !covered.contains("VEHICLE:" + v.getId() + ":RC")) {
                items.add(new ExpiringItem("VEHICLE_RECORD", null, DocumentType.RC.label(), o,
                        v.getRegistrationNumber(), v.getRegistrationExpiry(),
                        ChronoUnit.DAYS.between(today, v.getRegistrationExpiry()),
                        state(v.getRegistrationExpiry(), today)));
            }
        }
        items.sort(Comparator.comparing(ExpiringItem::expiryDate));
        return items;
    }

    private void apply(Document d, DocumentRequest r) {
        if (r.documentType() == null) {
            throw new BadRequestException("Document type is required");
        }
        Vehicle vehicle = r.vehicleId() == null ? null : vehicles.findById(r.vehicleId())
                .orElseThrow(() -> new BadRequestException("Selected vehicle does not exist"));
        Driver driver = r.driverId() == null ? null : drivers.findById(r.driverId())
                .orElseThrow(() -> new BadRequestException("Selected driver does not exist"));
        if ((vehicle == null) == (driver == null)) {
            throw new BadRequestException("Choose either a vehicle or a driver for this document");
        }
        if (vehicle != null && !r.documentType().forVehicle()) {
            throw new BadRequestException(r.documentType().label() + " belongs to a driver, not a vehicle");
        }
        if (driver != null && !r.documentType().forDriver()) {
            throw new BadRequestException(r.documentType().label() + " belongs to a vehicle, not a driver");
        }
        d.setDocumentType(r.documentType());
        d.setVehicle(vehicle);
        d.setDriver(driver);
        d.setDocumentNumber(limit(Text.clean(r.documentNumber()), 80, "Document number"));
        d.setIssuer(limit(Text.clean(r.issuer()), 150, "Issued by"));
        d.setIssueDate(r.issueDate());
        d.setExpiryDate(r.expiryDate());
        d.setNotes(limit(Text.clean(r.notes()), 1000, "Notes"));
        checkDates(d);
    }

    private static void checkDates(Document d) {
        if (d.getIssueDate() != null && d.getExpiryDate() != null && d.getExpiryDate().isBefore(d.getIssueDate())) {
            throw new BadRequestException("Expiry date must be after the issue date");
        }
    }

    private static String limit(String value, int max, String label) {
        if (value != null && value.length() > max) {
            throw new BadRequestException(label + " must be at most " + max + " characters");
        }
        return value;
    }

    private StoredFile store(MultipartFile upload) {
        if (upload.getSize() > maxFileBytes) {
            throw new BadRequestException("The file is too large. The limit is " + (maxFileBytes / (1024 * 1024))
                    + " MB.");
        }
        byte[] bytes;
        try {
            bytes = upload.getBytes();
        } catch (IOException e) {
            throw new BadRequestException("The file could not be read. Try again.");
        }
        var checked = FileValidator.check(upload.getOriginalFilename(), bytes, maxFileBytes);
        return files.saveAndFlush(new StoredFile(checked.fileName(), checked.contentType(), bytes, checked.sha256(),
                AuditServiceUser.name()));
    }

    private boolean referencedElsewhere(long fileId, long documentId) {
        return documents.findAll(Specs.equal("fileId", fileId)).stream().anyMatch(o -> !o.getId().equals(documentId));
    }

    private Document require(long id) {
        return documents.findById(id).orElseThrow(() -> new NotFoundException("Document", id));
    }

    private static Owner owner(Document d) {
        if (d.getVehicle() != null) {
            return new Owner("VEHICLE", d.getVehicle().getId(), d.getVehicle().getRegistrationNumber());
        }
        if (d.getDriver() != null) {
            return new Owner("DRIVER", d.getDriver().getId(), d.getDriver().getName());
        }
        return null;
    }

    static String state(LocalDate expiry, LocalDate today) {
        if (expiry == null) {
            return "NO_EXPIRY";
        }
        if (expiry.isBefore(today)) {
            return "EXPIRED";
        }
        return expiry.isAfter(today.plusDays(DEFAULT_REMINDER_DAYS)) ? "VALID" : "DUE_SOON";
    }

    static DocumentView view(Document d) {
        LocalDate today = LocalDate.now();
        return new DocumentView(d.getId(), d.getDocumentType(), d.getDocumentType().label(), owner(d),
                d.getDocumentNumber(), d.getIssuer(), d.getIssueDate(), d.getExpiryDate(),
                d.getExpiryDate() == null ? null : ChronoUnit.DAYS.between(today, d.getExpiryDate()),
                state(d.getExpiryDate(), today), d.getStatus(), d.getNotes(), d.getFileId() != null, d.getFileName(),
                d.getContentType(), d.getSizeBytes(), d.getPreviousId(), d.getUpdatedAt());
    }
}
