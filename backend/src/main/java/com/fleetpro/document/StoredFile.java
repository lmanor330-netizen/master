package com.fleetpro.document;

import com.fleetpro.tenant.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** An uploaded file's bytes, kept in PostgreSQL so they survive restarts and redeploys. */
@Entity
@Table(name = "stored_file")
public class StoredFile extends TenantEntity {

    @Column(name = "file_name", nullable = false, length = 200)
    private String fileName;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Column(nullable = false)
    private byte[] data;

    @Column(name = "uploaded_by", length = 100)
    private String uploadedBy;

    protected StoredFile() {
    }

    public StoredFile(String fileName, String contentType, byte[] data, String sha256, String uploadedBy) {
        this.fileName = fileName;
        this.contentType = contentType;
        this.data = data;
        this.sizeBytes = data.length;
        this.sha256 = sha256;
        this.uploadedBy = uploadedBy;
    }

    public String getFileName() { return fileName; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }
    public byte[] getData() { return data; }
    public String getUploadedBy() { return uploadedBy; }
}
