package com.tomatolive.rider.service;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.domain.VehicleType;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import com.tomatolive.rider.api.dto.AdminApproveRiderApplicationResponse;
import com.tomatolive.rider.api.dto.AdminRiderApplicationResponse;
import com.tomatolive.rider.api.dto.ApproveRiderApplicationResponse;
import com.tomatolive.rider.api.dto.RejectRiderApplicationRequest;
import com.tomatolive.rider.api.dto.RiderApplicationResponse;
import com.tomatolive.rider.api.dto.SubmitRiderApplicationRequest;
import com.tomatolive.rider.domain.RiderApplication;
import com.tomatolive.rider.repository.RiderApplicationRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RiderApplicationService {

    private static final int MAX_PAGE_SIZE = 50;

    private final RiderApplicationRepository applicationRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final int defaultMaxCapacity;

    public RiderApplicationService(
            RiderApplicationRepository applicationRepository,
            RiderProfileRepository riderProfileRepository,
            UserRepository userRepository,
            UserRoleRepository userRoleRepository,
            @Value("${app.rider.default-max-capacity:1}") int defaultMaxCapacity
    ) {
        if (defaultMaxCapacity < 1) {
            throw new IllegalStateException("app.rider.default-max-capacity must be >= 1.");
        }
        this.applicationRepository = applicationRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
        this.defaultMaxCapacity = defaultMaxCapacity;
    }

    @Transactional
    public RiderApplicationResponse submitApplication(UUID userId, SubmitRiderApplicationRequest req) {
        User applicant = userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "User account no longer exists."));

        if (applicant.getStatus() == UserStatus.SUSPENDED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_SUSPENDED",
                    "This account has been suspended.");
        }
        if (applicant.getStatus() != UserStatus.ACTIVE || !applicant.isEmailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EMAIL_VERIFICATION_REQUIRED",
                    "Your account must be ACTIVE with a verified email before submitting a rider application.");
        }

        validateVehicleDetails(req.vehicleType(), req.vehicleNumber(), req.licenseNumber());

        if (riderProfileRepository.findByUserId(userId).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "RIDER_ALREADY_EXISTS",
                    "You already have an approved rider profile.");
        }

        if (applicationRepository.existsByUserIdAndStatus(userId, ApplicationStatus.PENDING_APPROVAL)) {
            throw new ApiException(HttpStatus.CONFLICT, "APPLICATION_ALREADY_PENDING",
                    "You already have a pending rider application.");
        }

        RiderApplication app = new RiderApplication(
                applicant,
                req.vehicleType(),
                req.vehicleNumber(),
                req.licenseNumber()
        );
        return RiderApplicationResponse.from(applicationRepository.save(app));
    }

    @Transactional(readOnly = true)
    public List<RiderApplicationResponse> listMyApplications(UUID userId) {
        return applicationRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(RiderApplicationResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public PageResponse<RiderApplicationResponse> listForAdmin(
            ApplicationStatus status,
            int page,
            int size
    ) {
        Page<RiderApplication> result = fetchAdminPage(status, page, size);
        return new PageResponse<>(
                result.getContent().stream().map(RiderApplicationResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminRiderApplicationResponse> listForAdminWithApplicant(
            ApplicationStatus status,
            int page,
            int size
    ) {
        Page<RiderApplication> result = fetchAdminPage(status, page, size);
        return new PageResponse<>(
                result.getContent().stream().map(AdminRiderApplicationResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    private Page<RiderApplication> fetchAdminPage(ApplicationStatus status, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        return (status != null)
                ? applicationRepository.findByStatusOrderByCreatedAtAsc(status, pageable)
                : applicationRepository.findAllByOrderByCreatedAtDesc(pageable);
    }

    /**
     * Atomically approves a pending rider application:
     * 1. Marks application APPROVED with admin reviewer metadata (satisfies V3 CHECK).
     * 2. Grants or reactivates ROLE_RIDER without modifying existing CUSTOMER/RESTAURANT roles.
     * 3. Creates RiderProfile with defaultMaxCapacity (isOnline=false, reserved=0, active=0).
     */
    @Transactional
    public ApproveRiderApplicationResponse approveApplication(UUID applicationId, UUID adminUserId) {
        ApprovedRider result = executeApproval(applicationId, adminUserId);
        return new ApproveRiderApplicationResponse(
                RiderApplicationResponse.from(result.application()),
                result.riderId()
        );
    }

    @Transactional
    public AdminApproveRiderApplicationResponse approveApplicationForAdmin(UUID applicationId, UUID adminUserId) {
        ApprovedRider result = executeApproval(applicationId, adminUserId);
        return new AdminApproveRiderApplicationResponse(
                AdminRiderApplicationResponse.from(result.application()),
                result.riderId()
        );
    }

    private ApprovedRider executeApproval(UUID applicationId, UUID adminUserId) {
        RiderApplication app = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "APPLICATION_NOT_FOUND",
                        "Rider application not found."));

        if (app.getStatus() != ApplicationStatus.PENDING_APPROVAL) {
            throw new ApiException(HttpStatus.CONFLICT, "APPLICATION_ALREADY_REVIEWED",
                    "This application has already been reviewed.");
        }

        User admin = userRepository.findById(adminUserId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "Admin account no longer exists."));
        User applicant = app.getUser();

        if (applicant.getStatus() != UserStatus.ACTIVE || !applicant.isEmailVerified()) {
            throw new ApiException(HttpStatus.CONFLICT, "APPLICANT_NOT_ELIGIBLE",
                    "Applicant must be ACTIVE with a verified email before approval.");
        }

        if (riderProfileRepository.findByUserId(applicant.getId()).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "RIDER_ALREADY_EXISTS",
                    "This applicant already has a rider profile.");
        }

        Instant now = Instant.now();
        app.approve(admin, now);
        app = applicationRepository.save(app);

        UserRole existingRole = userRoleRepository.findByUserIdAndRole(applicant.getId(), RoleName.RIDER)
                .orElse(null);
        if (existingRole == null) {
            userRoleRepository.save(new UserRole(applicant, RoleName.RIDER, admin));
        } else if (!existingRole.isActive()) {
            existingRole.reactivate();
            userRoleRepository.save(existingRole);
        }

        RiderProfile profile = new RiderProfile(
                applicant,
                app.getVehicleType(),
                app.getVehicleNumber(),
                app.getLicenseNumber(),
                defaultMaxCapacity
        );
        profile = riderProfileRepository.save(profile);

        return new ApprovedRider(app, profile.getId());
    }

    @Transactional
    public RiderApplicationResponse rejectApplication(
            UUID applicationId,
            UUID adminUserId,
            RejectRiderApplicationRequest req
    ) {
        return RiderApplicationResponse.from(executeRejection(applicationId, adminUserId, req));
    }

    @Transactional
    public AdminRiderApplicationResponse rejectApplicationForAdmin(
            UUID applicationId,
            UUID adminUserId,
            RejectRiderApplicationRequest req
    ) {
        return AdminRiderApplicationResponse.from(executeRejection(applicationId, adminUserId, req));
    }

    private RiderApplication executeRejection(
            UUID applicationId,
            UUID adminUserId,
            RejectRiderApplicationRequest req
    ) {
        RiderApplication app = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "APPLICATION_NOT_FOUND",
                        "Rider application not found."));

        if (app.getStatus() != ApplicationStatus.PENDING_APPROVAL) {
            throw new ApiException(HttpStatus.CONFLICT, "APPLICATION_ALREADY_REVIEWED",
                    "This application has already been reviewed.");
        }

        User admin = userRepository.findById(adminUserId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "Admin account no longer exists."));

        app.reject(admin, req.rejectionReason(), Instant.now());
        return applicationRepository.save(app);
    }

    private record ApprovedRider(RiderApplication application, UUID riderId) {}

    private void validateVehicleDetails(VehicleType type, String vehicleNumber, String licenseNumber) {
        if (type == VehicleType.BICYCLE) {
            return;
        }
        if (vehicleNumber == null || vehicleNumber.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "vehicleNumber is required for " + type + " applications.");
        }
        if (licenseNumber == null || licenseNumber.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "licenseNumber is required for " + type + " applications.");
        }
    }
}
