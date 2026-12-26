package com.tomatolive.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
@Table(name = "rider_profiles")
public class RiderProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_type", nullable = false, length = 30)
    private VehicleType vehicleType = VehicleType.BIKE;

    @Column(name = "vehicle_number", length = 40)
    private String vehicleNumber;

    @Column(name = "license_number", length = 60)
    private String licenseNumber;

    @Column(name = "is_online", nullable = false)
    private boolean online = false;

    @Column(name = "last_location_at")
    private Instant lastLocationAt;

    @Column(name = "last_latitude", precision = 9, scale = 6)
    private BigDecimal lastLatitude;

    @Column(name = "last_longitude", precision = 9, scale = 6)
    private BigDecimal lastLongitude;

    @Column(name = "max_capacity", nullable = false)
    private int maxCapacity = 1;

    @Column(name = "reserved_capacity", nullable = false)
    private int reservedCapacity = 0;

    @Column(name = "active_capacity", nullable = false)
    private int activeCapacity = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RiderProfile() {
    }

    public RiderProfile(User user, VehicleType vehicleType, int maxCapacity) {
        this(user, vehicleType, null, null, maxCapacity);
    }

    public RiderProfile(
            User user,
            VehicleType vehicleType,
            String vehicleNumber,
            String licenseNumber,
            int maxCapacity
    ) {
        this.user = user;
        this.vehicleType = vehicleType;
        this.vehicleNumber = (vehicleNumber == null || vehicleNumber.isBlank()) ? null : vehicleNumber.trim();
        this.licenseNumber = (licenseNumber == null || licenseNumber.isBlank()) ? null : licenseNumber.trim();
        this.maxCapacity = maxCapacity;
        this.reservedCapacity = 0;
        this.activeCapacity = 0;
        this.online = false;
    }

    public void setLastLocation(BigDecimal latitude, BigDecimal longitude, Instant timestamp) {
        this.lastLatitude = latitude;
        this.lastLongitude = longitude;
        this.lastLocationAt = timestamp;
    }

    public void updateFreshLocation(BigDecimal latitude, BigDecimal longitude, Instant timestamp, boolean online) {
        this.lastLatitude = latitude;
        this.lastLongitude = longitude;
        this.lastLocationAt = timestamp;
        this.online = online;
    }

    public void markOffline() {
        this.online = false;
    }

    public boolean hasAvailableCapacity() {
        return this.activeCapacity + this.reservedCapacity < this.maxCapacity;
    }

    public void reserveCapacity() {
        if (!hasAvailableCapacity()) {
            throw new IllegalStateException("Rider has no available capacity to reserve.");
        }
        this.reservedCapacity += 1;
    }

    public void releaseReservedCapacity() {
        if (this.reservedCapacity <= 0) {
            throw new IllegalStateException("Rider reserved_capacity cannot go below zero.");
        }
        this.reservedCapacity -= 1;
    }

    public void promoteReservedToActive() {
        if (this.reservedCapacity <= 0) {
            throw new IllegalStateException("Rider reserved_capacity cannot go below zero on accept.");
        }
        this.reservedCapacity -= 1;
        this.activeCapacity += 1;
    }

    public void releaseActiveCapacity() {
        if (this.activeCapacity <= 0) {
            throw new IllegalStateException("Rider active_capacity cannot go below zero on delivery.");
        }
        this.activeCapacity -= 1;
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

    public VehicleType getVehicleType() {
        return vehicleType;
    }

    public String getVehicleNumber() {
        return vehicleNumber;
    }

    public String getLicenseNumber() {
        return licenseNumber;
    }

    public boolean isOnline() {
        return online;
    }

    public Instant getLastLocationAt() {
        return lastLocationAt;
    }

    public BigDecimal getLastLatitude() {
        return lastLatitude;
    }

    public BigDecimal getLastLongitude() {
        return lastLongitude;
    }

    public int getMaxCapacity() {
        return maxCapacity;
    }

    public int getReservedCapacity() {
        return reservedCapacity;
    }

    public int getActiveCapacity() {
        return activeCapacity;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
