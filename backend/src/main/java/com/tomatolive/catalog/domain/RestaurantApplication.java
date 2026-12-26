package com.tomatolive.catalog.domain;

import com.tomatolive.identity.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "restaurant_applications")
public class RestaurantApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "restaurant_name", nullable = false, length = 150)
    private String restaurantName;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "business_license_ref", length = 100)
    private String businessLicenseRef;

    @Column(name = "contact_phone", length = 30)
    private String contactPhone;

    @Column(name = "address_line", nullable = false, length = 500)
    private String addressLine;

    @Column(name = "latitude", nullable = false, precision = 9, scale = 6)
    private BigDecimal latitude;

    @Column(name = "longitude", nullable = false, precision = 9, scale = 6)
    private BigDecimal longitude;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private ApplicationStatus status = ApplicationStatus.PENDING_APPROVAL;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by")
    private User reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RestaurantApplication() {
    }

    public RestaurantApplication(
            User user,
            String restaurantName,
            String description,
            String businessLicenseRef,
            String contactPhone,
            String addressLine,
            BigDecimal latitude,
            BigDecimal longitude
    ) {
        this.user = user;
        this.restaurantName = restaurantName.trim();
        this.description = normalizeOptional(description);
        this.businessLicenseRef = normalizeOptional(businessLicenseRef);
        this.contactPhone = normalizeOptional(contactPhone);
        this.addressLine = addressLine.trim();
        this.latitude = latitude;
        this.longitude = longitude;
        this.status = ApplicationStatus.PENDING_APPROVAL;
    }

    public void approve(User admin, Instant now) {
        this.status = ApplicationStatus.APPROVED;
        this.reviewedBy = admin;
        this.reviewedAt = now;
        this.rejectionReason = null;
    }

    public void reject(User admin, String reason, Instant now) {
        this.status = ApplicationStatus.REJECTED;
        this.reviewedBy = admin;
        this.reviewedAt = now;
        this.rejectionReason = reason.trim();
    }

    private static String normalizeOptional(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public String getRestaurantName() {
        return restaurantName;
    }

    public String getDescription() {
        return description;
    }

    public String getBusinessLicenseRef() {
        return businessLicenseRef;
    }

    public String getContactPhone() {
        return contactPhone;
    }

    public String getAddressLine() {
        return addressLine;
    }

    public BigDecimal getLatitude() {
        return latitude;
    }

    public BigDecimal getLongitude() {
        return longitude;
    }

    public ApplicationStatus getStatus() {
        return status;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public User getReviewedBy() {
        return reviewedBy;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
