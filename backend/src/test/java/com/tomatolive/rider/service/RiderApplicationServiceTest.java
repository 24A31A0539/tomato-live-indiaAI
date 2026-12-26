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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RiderApplicationServiceTest {

    @Mock private RiderApplicationRepository applicationRepository;
    @Mock private RiderProfileRepository riderProfileRepository;
    @Mock private UserRepository userRepository;
    @Mock private UserRoleRepository userRoleRepository;

    private RiderApplicationService service;

    @BeforeEach
    void setUp() {
        service = new RiderApplicationService(
                applicationRepository, riderProfileRepository, userRepository, userRoleRepository, 1
        );
    }

    @Test
    void rejectsInvalidDefaultMaxCapacity() {
        assertThatThrownBy(() -> new RiderApplicationService(
                applicationRepository, riderProfileRepository, userRepository, userRoleRepository, 0
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("default-max-capacity");
    }

    @Test
    void submitRejectsUnverifiedAndSuspendedUsers() {
        UUID pendingId = UUID.randomUUID();
        User pending = new User("p@example.com", "hash", "Pending", null);
        ReflectionTestUtils.setField(pending, "id", pendingId);
        when(userRepository.findById(pendingId)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> service.submitApplication(
                pendingId, new SubmitRiderApplicationRequest(VehicleType.BICYCLE, null, null)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(a.getCode()).isEqualTo("EMAIL_VERIFICATION_REQUIRED");
                });

        UUID suspendedId = UUID.randomUUID();
        User suspended = verifiedUser(suspendedId, "s@example.com");
        suspended.setStatus(UserStatus.SUSPENDED);
        when(userRepository.findById(suspendedId)).thenReturn(Optional.of(suspended));

        assertThatThrownBy(() -> service.submitApplication(
                suspendedId, new SubmitRiderApplicationRequest(VehicleType.BICYCLE, null, null)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(a.getCode()).isEqualTo("ACCOUNT_SUSPENDED");
                });
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void submitRequiresVehicleAndLicenseForMotorizedTypesButAllowsOptionalForBicycle() {
        UUID userId = UUID.randomUUID();
        User user = verifiedUser(userId, "r@example.com");
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        for (VehicleType motorized : new VehicleType[]{VehicleType.BIKE, VehicleType.SCOOTER, VehicleType.CAR}) {
            assertThatThrownBy(() -> service.submitApplication(
                    userId, new SubmitRiderApplicationRequest(motorized, " ", "DL-123")))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> {
                        ApiException a = (ApiException) ex;
                        assertThat(a.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(a.getCode()).isEqualTo("VALIDATION_ERROR");
                    });

            assertThatThrownBy(() -> service.submitApplication(
                    userId, new SubmitRiderApplicationRequest(motorized, "TS09AB1234", null)))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> {
                        ApiException a = (ApiException) ex;
                        assertThat(a.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(a.getCode()).isEqualTo("VALIDATION_ERROR");
                    });
        }

        when(riderProfileRepository.findByUserId(userId)).thenReturn(Optional.empty());
        when(applicationRepository.existsByUserIdAndStatus(userId, ApplicationStatus.PENDING_APPROVAL))
                .thenReturn(false);
        when(applicationRepository.save(any())).thenAnswer(inv -> {
            RiderApplication saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            return saved;
        });

        RiderApplicationResponse bicycleRes = service.submitApplication(
                userId, new SubmitRiderApplicationRequest(VehicleType.BICYCLE, null, null));

        assertThat(bicycleRes.vehicleType()).isEqualTo(VehicleType.BICYCLE);
        assertThat(bicycleRes.vehicleNumber()).isNull();
        assertThat(bicycleRes.licenseNumber()).isNull();
        assertThat(bicycleRes.status()).isEqualTo(ApplicationStatus.PENDING_APPROVAL);
    }

    @Test
    void submitRejectsDuplicatePendingOrExistingRiderProfile() {
        UUID userId = UUID.randomUUID();
        User user = verifiedUser(userId, "r@example.com");
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(riderProfileRepository.findByUserId(userId))
                .thenReturn(Optional.of(new RiderProfile(user, VehicleType.BIKE, "V1", "L1", 1)));

        assertThatThrownBy(() -> service.submitApplication(
                userId, new SubmitRiderApplicationRequest(VehicleType.BIKE, "V1", "L1")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("RIDER_ALREADY_EXISTS"));

        when(riderProfileRepository.findByUserId(userId)).thenReturn(Optional.empty());
        when(applicationRepository.existsByUserIdAndStatus(userId, ApplicationStatus.PENDING_APPROVAL))
                .thenReturn(true);

        assertThatThrownBy(() -> service.submitApplication(
                userId, new SubmitRiderApplicationRequest(VehicleType.BIKE, "V1", "L1")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("APPLICATION_ALREADY_PENDING"));
    }

    @Test
    void approveAtomicallyGrantsRiderRoleCreatesProfileWithDefaultCapacityAndNeverDeletesOtherRoles() {
        UUID appId = UUID.randomUUID();
        UUID applicantId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        User applicant = verifiedUser(applicantId, "multi@example.com");
        User admin = verifiedUser(adminId, "admin@example.com");
        RiderApplication app = new RiderApplication(applicant, VehicleType.SCOOTER, "TS09CD5678", "DL-9876");
        ReflectionTestUtils.setField(app, "id", appId);

        when(applicationRepository.findByIdForUpdate(appId)).thenReturn(Optional.of(app));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(riderProfileRepository.findByUserId(applicantId)).thenReturn(Optional.empty());
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRoleRepository.findByUserIdAndRole(applicantId, RoleName.RIDER)).thenReturn(Optional.empty());
        when(riderProfileRepository.save(any())).thenAnswer(inv -> {
            RiderProfile p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        ApproveRiderApplicationResponse res = service.approveApplication(appId, adminId);

        assertThat(res.application().status()).isEqualTo(ApplicationStatus.APPROVED);
        assertThat(res.application().reviewedBy()).isEqualTo(adminId);
        assertThat(res.application().reviewedAt()).isNotNull();
        assertThat(res.riderId()).isNotNull();

        ArgumentCaptor<UserRole> roleCaptor = ArgumentCaptor.forClass(UserRole.class);
        verify(userRoleRepository).save(roleCaptor.capture());
        assertThat(roleCaptor.getValue().getRole()).isEqualTo(RoleName.RIDER);
        assertThat(roleCaptor.getValue().isActive()).isTrue();
        verify(userRoleRepository, never()).delete(any());

        ArgumentCaptor<RiderProfile> profileCaptor = ArgumentCaptor.forClass(RiderProfile.class);
        verify(riderProfileRepository).save(profileCaptor.capture());
        RiderProfile savedProfile = profileCaptor.getValue();
        assertThat(savedProfile.getMaxCapacity()).isEqualTo(1);
        assertThat(savedProfile.getReservedCapacity()).isZero();
        assertThat(savedProfile.getActiveCapacity()).isZero();
        assertThat(savedProfile.isOnline()).isFalse();
        assertThat(savedProfile.getVehicleNumber()).isEqualTo("TS09CD5678");
        assertThat(savedProfile.getLicenseNumber()).isEqualTo("DL-9876");
    }

    @Test
    void approveReactivatesExistingInactiveRiderRole() {
        UUID appId = UUID.randomUUID();
        UUID applicantId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        User applicant = verifiedUser(applicantId, "returning@example.com");
        User admin = verifiedUser(adminId, "admin@example.com");
        RiderApplication app = new RiderApplication(applicant, VehicleType.BICYCLE, null, null);
        ReflectionTestUtils.setField(app, "id", appId);

        UserRole inactiveRole = new UserRole(applicant, RoleName.RIDER, admin);
        inactiveRole.revoke(Instant.now().minusSeconds(3600));

        when(applicationRepository.findByIdForUpdate(appId)).thenReturn(Optional.of(app));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(riderProfileRepository.findByUserId(applicantId)).thenReturn(Optional.empty());
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRoleRepository.findByUserIdAndRole(applicantId, RoleName.RIDER)).thenReturn(Optional.of(inactiveRole));
        when(riderProfileRepository.save(any())).thenAnswer(inv -> {
            RiderProfile p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        service.approveApplication(appId, adminId);

        assertThat(inactiveRole.isActive()).isTrue();
        assertThat(inactiveRole.getRevokedAt()).isNull();
        verify(userRoleRepository).save(inactiveRole);
    }

    @Test
    void approveRejectsAlreadyReviewedAndRejectSetsReasonWithoutGrantingRole() {
        UUID appId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        User applicant = verifiedUser(UUID.randomUUID(), "a@example.com");
        User admin = verifiedUser(adminId, "admin@example.com");

        RiderApplication app = new RiderApplication(applicant, VehicleType.BIKE, "TS01", "DL-1");
        when(applicationRepository.findByIdForUpdate(appId)).thenReturn(Optional.of(app));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        RiderApplicationResponse rejected = service.rejectApplication(
                appId, adminId, new RejectRiderApplicationRequest("Blurry license")
        );

        assertThat(rejected.status()).isEqualTo(ApplicationStatus.REJECTED);
        assertThat(rejected.rejectionReason()).isEqualTo("Blurry license");
        verify(userRoleRepository, never()).save(any());
        verify(riderProfileRepository, never()).save(any());

        assertThatThrownBy(() -> service.approveApplication(appId, adminId))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("APPLICATION_ALREADY_REVIEWED"));
    }

    @Test
    void adminListApproveAndRejectIncludeApplicantIdentityAndHandleMissingPhone() {
        UUID appId = UUID.randomUUID();
        UUID applicantId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        User applicant = new User("karthik@example.com", "secret-hash", "Karthik Verma", null);
        applicant.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(applicant, "id", applicantId);

        User admin = verifiedUser(adminId, "admin@example.com");
        RiderApplication app = new RiderApplication(applicant, VehicleType.SCOOTER, "TS09XY4321", "DL-2026-888");
        ReflectionTestUtils.setField(app, "id", appId);

        PageRequest pageable = PageRequest.of(0, 5);
        when(applicationRepository.findByStatusOrderByCreatedAtAsc(ApplicationStatus.PENDING_APPROVAL, pageable))
                .thenReturn(new PageImpl<>(List.of(app), pageable, 1));

        PageResponse<AdminRiderApplicationResponse> page =
                service.listForAdminWithApplicant(ApplicationStatus.PENDING_APPROVAL, 0, 5);

        assertThat(page.totalElements()).isEqualTo(1);
        AdminRiderApplicationResponse row = page.content().get(0);
        assertThat(row.applicantName()).isEqualTo("Karthik Verma");
        assertThat(row.applicantEmail()).isEqualTo("karthik@example.com");
        assertThat(row.applicantPhone()).isNull();

        when(applicationRepository.findByIdForUpdate(appId)).thenReturn(Optional.of(app));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        AdminRiderApplicationResponse rejected = service.rejectApplicationForAdmin(
                appId, adminId, new RejectRiderApplicationRequest("Blurry license")
        );
        assertThat(rejected.applicantName()).isEqualTo("Karthik Verma");
        assertThat(rejected.applicantEmail()).isEqualTo("karthik@example.com");
        assertThat(rejected.status()).isEqualTo(ApplicationStatus.REJECTED);
        assertThat(rejected.rejectionReason()).isEqualTo("Blurry license");

        RiderApplication app2 = new RiderApplication(applicant, VehicleType.BICYCLE, null, null);
        UUID app2Id = UUID.randomUUID();
        ReflectionTestUtils.setField(app2, "id", app2Id);
        when(applicationRepository.findByIdForUpdate(app2Id)).thenReturn(Optional.of(app2));
        when(riderProfileRepository.findByUserId(applicantId)).thenReturn(Optional.empty());
        when(userRoleRepository.findByUserIdAndRole(applicantId, RoleName.RIDER)).thenReturn(Optional.empty());
        when(riderProfileRepository.save(any())).thenAnswer(inv -> {
            RiderProfile p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        AdminApproveRiderApplicationResponse approved = service.approveApplicationForAdmin(app2Id, adminId);
        assertThat(approved.application().applicantName()).isEqualTo("Karthik Verma");
        assertThat(approved.application().applicantEmail()).isEqualTo("karthik@example.com");
        assertThat(approved.application().status()).isEqualTo(ApplicationStatus.APPROVED);
        assertThat(approved.riderId()).isNotNull();
    }

    private User verifiedUser(UUID id, String email) {
        User u = new User(email, "hash", "Test User", null);
        u.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }
}
