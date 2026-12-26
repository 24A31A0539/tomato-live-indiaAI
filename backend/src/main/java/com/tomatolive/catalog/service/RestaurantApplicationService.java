package com.tomatolive.catalog.service;

import com.tomatolive.catalog.api.dto.AdminApproveRestaurantApplicationResponse;
import com.tomatolive.catalog.api.dto.AdminRestaurantApplicationResponse;
import com.tomatolive.catalog.api.dto.ApproveRestaurantApplicationResponse;
import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.catalog.api.dto.RejectRestaurantApplicationRequest;
import com.tomatolive.catalog.api.dto.RestaurantApplicationResponse;
import com.tomatolive.catalog.api.dto.SubmitRestaurantApplicationRequest;
import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.catalog.domain.RestaurantApplication;
import com.tomatolive.catalog.repository.RestaurantApplicationRepository;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RestaurantApplicationService {

    private static final int MAX_PAGE_SIZE = 50;

    private final RestaurantApplicationRepository applicationRepository;
    private final RestaurantProfileRepository restaurantProfileRepository;
    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;

    public RestaurantApplicationService(
            RestaurantApplicationRepository applicationRepository,
            RestaurantProfileRepository restaurantProfileRepository,
            UserRepository userRepository,
            UserRoleRepository userRoleRepository
    ) {
        this.applicationRepository = applicationRepository;
        this.restaurantProfileRepository = restaurantProfileRepository;
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
    }

    @Transactional
    public RestaurantApplicationResponse submitApplication(UUID userId, SubmitRestaurantApplicationRequest req) {
        User applicant = userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "User account no longer exists."));

        if (applicant.getStatus() != UserStatus.ACTIVE || !applicant.isEmailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EMAIL_VERIFICATION_REQUIRED",
                    "Your account must be ACTIVE with a verified email before submitting a restaurant application.");
        }

        if (restaurantProfileRepository.existsByUserId(userId)) {
            throw new ApiException(HttpStatus.CONFLICT, "RESTAURANT_ALREADY_EXISTS",
                    "You already own a restaurant profile.");
        }

        if (applicationRepository.existsByUserIdAndStatus(userId, ApplicationStatus.PENDING_APPROVAL)) {
            throw new ApiException(HttpStatus.CONFLICT, "APPLICATION_ALREADY_PENDING",
                    "You already have a pending restaurant application.");
        }

        RestaurantApplication app = new RestaurantApplication(
                applicant,
                req.restaurantName(),
                req.description(),
                req.businessLicenseRef(),
                req.contactPhone(),
                req.addressLine(),
                req.latitude(),
                req.longitude()
        );
        return RestaurantApplicationResponse.from(applicationRepository.save(app));
    }

    @Transactional(readOnly = true)
    public List<RestaurantApplicationResponse> listMyApplications(UUID userId) {
        return applicationRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(RestaurantApplicationResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public PageResponse<RestaurantApplicationResponse> listForAdmin(
            ApplicationStatus status,
            int page,
            int size
    ) {
        Page<RestaurantApplication> result = fetchAdminPage(status, page, size);
        return new PageResponse<>(
                result.getContent().stream().map(RestaurantApplicationResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminRestaurantApplicationResponse> listForAdminWithApplicant(
            ApplicationStatus status,
            int page,
            int size
    ) {
        Page<RestaurantApplication> result = fetchAdminPage(status, page, size);
        return new PageResponse<>(
                result.getContent().stream().map(AdminRestaurantApplicationResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    private Page<RestaurantApplication> fetchAdminPage(ApplicationStatus status, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        return (status != null)
                ? applicationRepository.findByStatusOrderByCreatedAtAsc(status, pageable)
                : applicationRepository.findAllByOrderByCreatedAtDesc(pageable);
    }

    @Transactional
    public ApproveRestaurantApplicationResponse approveApplication(UUID applicationId, UUID adminUserId) {
        ApprovedRestaurant result = executeApproval(applicationId, adminUserId);
        return new ApproveRestaurantApplicationResponse(
                RestaurantApplicationResponse.from(result.application()),
                result.restaurantId()
        );
    }

    @Transactional
    public AdminApproveRestaurantApplicationResponse approveApplicationForAdmin(UUID applicationId, UUID adminUserId) {
        ApprovedRestaurant result = executeApproval(applicationId, adminUserId);
        return new AdminApproveRestaurantApplicationResponse(
                AdminRestaurantApplicationResponse.from(result.application()),
                result.restaurantId()
        );
    }

    private ApprovedRestaurant executeApproval(UUID applicationId, UUID adminUserId) {
        RestaurantApplication app = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "APPLICATION_NOT_FOUND",
                        "Restaurant application not found."));

        if (app.getStatus() != ApplicationStatus.PENDING_APPROVAL) {
            throw new ApiException(HttpStatus.CONFLICT, "APPLICATION_ALREADY_REVIEWED",
                    "This application has already been reviewed.");
        }

        User admin = userRepository.findById(adminUserId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "Admin account no longer exists."));
        User applicant = app.getUser();

        if (restaurantProfileRepository.existsByUserId(applicant.getId())) {
            throw new ApiException(HttpStatus.CONFLICT, "RESTAURANT_ALREADY_EXISTS",
                    "This applicant already owns a restaurant profile.");
        }

        Instant now = Instant.now();
        app.approve(admin, now);
        app = applicationRepository.save(app);

        UserRole existingRole = userRoleRepository.findByUserIdAndRole(applicant.getId(), RoleName.RESTAURANT)
                .orElse(null);
        if (existingRole == null) {
            userRoleRepository.save(new UserRole(applicant, RoleName.RESTAURANT, admin));
        } else if (!existingRole.isActive()) {
            existingRole.reactivate();
            userRoleRepository.save(existingRole);
        }

        RestaurantProfile profile = new RestaurantProfile(
                applicant,
                app.getRestaurantName(),
                app.getDescription(),
                app.getContactPhone(),
                app.getAddressLine(),
                app.getLatitude(),
                app.getLongitude()
        );
        profile = restaurantProfileRepository.save(profile);

        return new ApprovedRestaurant(app, profile.getId());
    }

    @Transactional
    public RestaurantApplicationResponse rejectApplication(
            UUID applicationId,
            UUID adminUserId,
            RejectRestaurantApplicationRequest req
    ) {
        return RestaurantApplicationResponse.from(executeRejection(applicationId, adminUserId, req));
    }

    @Transactional
    public AdminRestaurantApplicationResponse rejectApplicationForAdmin(
            UUID applicationId,
            UUID adminUserId,
            RejectRestaurantApplicationRequest req
    ) {
        return AdminRestaurantApplicationResponse.from(executeRejection(applicationId, adminUserId, req));
    }

    private RestaurantApplication executeRejection(
            UUID applicationId,
            UUID adminUserId,
            RejectRestaurantApplicationRequest req
    ) {
        RestaurantApplication app = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "APPLICATION_NOT_FOUND",
                        "Restaurant application not found."));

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

    private record ApprovedRestaurant(RestaurantApplication application, UUID restaurantId) {}
}
