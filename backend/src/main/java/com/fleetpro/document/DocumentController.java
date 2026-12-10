package com.fleetpro.document;

import java.time.LocalDate;
import java.util.List;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.fleetpro.common.PageResponse;
import com.fleetpro.document.DocumentService.DocumentRequest;
import com.fleetpro.document.DocumentService.DocumentView;

/** Documents (FLEET_VIEW to read, FLEET_EDIT to change; see SecurityConfig). */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentService service;

    public DocumentController(DocumentService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<DocumentView> list(@RequestParam(required = false) String q,
            @RequestParam(required = false) DocumentType type, @RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) Long driverId, @RequestParam(required = false) Document.Status status,
            @RequestParam(required = false) String expiry, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.list(q, type, vehicleId, driverId, status, expiry, page, size);
    }

    @GetMapping("/expiring")
    public List<DocumentService.ExpiringItem> expiring(@RequestParam(defaultValue = "30") int days) {
        return service.expiring(days);
    }

    @GetMapping("/types")
    public List<java.util.Map<String, Object>> types() {
        return java.util.Arrays.stream(DocumentType.values()).map(t -> java.util.Map.<String, Object>of(
                "value", t.name(), "label", t.label(), "vehicle", t.forVehicle(), "driver", t.forDriver())).toList();
    }

    @GetMapping("/{id}")
    public DocumentView get(@PathVariable long id) {
        return service.get(id);
    }

    @GetMapping("/{id}/history")
    public List<DocumentView> history(@PathVariable long id) {
        return service.history(id);
    }

    /** Multipart: document fields plus an optional {@code file}. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentView create(@RequestParam DocumentType documentType, @RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) Long driverId, @RequestParam(required = false) String documentNumber,
            @RequestParam(required = false) String issuer, @RequestParam(required = false) LocalDate issueDate,
            @RequestParam(required = false) LocalDate expiryDate, @RequestParam(required = false) String notes,
            @RequestPart(required = false) MultipartFile file) {
        return service.create(new DocumentRequest(documentType, vehicleId, driverId, documentNumber, issuer, issueDate,
                expiryDate, notes), file);
    }

    @PutMapping("/{id}")
    public DocumentView update(@PathVariable long id, @RequestBody DocumentRequest request) {
        return service.update(id, request);
    }

    @PostMapping(path = "/{id}/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public DocumentView replaceFile(@PathVariable long id, @RequestPart MultipartFile file) {
        return service.replaceFile(id, file);
    }

    @PostMapping(path = "/{id}/renew", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public DocumentView renew(@PathVariable long id, @RequestParam(required = false) String documentNumber,
            @RequestParam(required = false) String issuer, @RequestParam(required = false) LocalDate issueDate,
            @RequestParam(required = false) LocalDate expiryDate, @RequestParam(required = false) String notes,
            @RequestPart(required = false) MultipartFile file) {
        return service.renew(id, new DocumentRequest(null, null, null, documentNumber, issuer, issueDate, expiryDate,
                notes), file);
    }

    /**
     * The attached file. Sent as a download unless {@code inline=true} and it is an image (shown in the app).
     * PDFs are always downloaded so they never run inside the app's origin.
     */
    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable long id, @RequestParam(defaultValue = "false") boolean inline) {
        StoredFile f = service.file(id);
        boolean showInline = inline && f.getContentType().startsWith("image/");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(f.getContentType()))
                .contentLength(f.getSizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, (showInline ? ContentDisposition.inline()
                        : ContentDisposition.attachment()).filename(f.getFileName()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("Content-Security-Policy", "default-src 'none'; img-src 'self'; style-src 'none'; "
                        + "sandbox")
                .body(f.getData());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(@PathVariable long id) {
        service.archive(id);
    }
}
