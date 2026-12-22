package com.gamagerecruiters.marketplace.modules.messaging.domain;

/**
 * Embedded image attachment metadata persisted inside a chat {@link Message}.
 */
public class MessageAttachment {

    private String id;
    private String url;
    private String publicId;
    private String fileName;
    private String contentType;
    private long sizeBytes;

    public MessageAttachment() {
    }

    public MessageAttachment(
            String id,
            String url,
            String publicId,
            String fileName,
            String contentType,
            long sizeBytes
    ) {
        this.id = id;
        this.url = url;
        this.publicId = publicId;
        this.fileName = fileName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getPublicId() {
        return publicId;
    }

    public void setPublicId(String publicId) {
        this.publicId = publicId;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public void setSizeBytes(long sizeBytes) {
        this.sizeBytes = sizeBytes;
    }
}
