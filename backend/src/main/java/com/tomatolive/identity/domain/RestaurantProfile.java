package com.tomatolive.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "restaurant_profiles")
public class RestaurantProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(name = "restaurant_name", nullable = false, length = 150)
    private String restaurantName;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "contact_phone", length = 30)
    private String contactPhone;

    @Column(name = "address_line", nullable = false, length = 500)
    private String addressLine;

    @Column(name = "latitude", nullable = false, precision = 9, scale = 6)
    private BigDecimal latitude;

    @Column(name = "longitude", nullable = false, precision = 9, scale = 6)
    private BigDecimal longitude;

    @Column(name = "is_open", nullable = false)
    private boolean open = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RestaurantProfile() {
    }

    public RestaurantProfile(
            User user,
            String restaurantName,
            String addressLine,
            BigDecimal latitude,
            BigDecimal longitude
    ) {
        this(user, restaurantName, null, null, addressLine, latitude, longitude);
    }

    public RestaurantProfile(
            User user,
            String restaurantName,
            String description,
            String contactPhone,
            String addressLine,
            BigDecimal latitude,
            BigDecimal longitude
    ) {
        this.user = user;
        this.restaurantName = restaurantName.trim();
        this.description = normalizeOptional(description);
        this.contactPhone = normalizeOptional(contactPhone);
        this.addressLine = addressLine.trim();
        this.latitude = latitude;
        this.longitude = longitude;
        this.open = true;
    }

    public void updateDetails(
            String restaurantName,
            String description,
            String contactPhone,
            String addressLine,
            BigDecimal latitude,
            BigDecimal longitude,
            boolean open
    ) {
        this.restaurantName = restaurantName.trim();
        this.description = normalizeOptional(description);
        this.contactPhone = normalizeOptional(contactPhone);
        this.addressLine = addressLine.trim();
        this.latitude = latitude;
        this.longitude = longitude;
        this.open = open;
    }

    public void setOpen(boolean open) {
        this.open = open;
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

    public boolean isOpen() {
        return open;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
