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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RestaurantApplicationServiceTest {

    @Mock private RestaurantApplicationRepository applicationRepository;
    @Mock private RestaurantProfileRepository restaurantProfileRepository;
    @Mock private UserRepository userRepository;
    @Mock private UserRoleRepository userRoleRepository;

    private RestaurantApplicationService service;

    @BeforeEach
    void setUp() {
        service = new RestaurantApplicationService(
                applicationRepository, restaurantProfileRepository, userRepository, userRoleRepository
        );
    }

    private SubmitRestaurantApplicationRequest sampleReq() {
        return new SubmitRestaurantApplicationRequest(
                "Spice Garden", "Fresh South Indian", "FSSAI-123", "9876543210",
                "42 Banjara Hills", new BigDecimal("17.412600"), new BigDecimal("78.448200")
        );
    }

    @Test
    void submitRejectsUnverifiedUser() {
        UUID userId = UUID.randomUUID();
        User pending = new User("u@example.com", "hash", "Owner", null);
        ReflectionTestUtils.setField(pending, "id", userId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> service.submitApplication(userId, sampleReq()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(a.getCode()).isEqualTo("EMAIL_VERIFICATION_REQUIRED");
                });
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void submitRejectsDuplicatePendingApplication() {
        UUID userId = UUID.randomUUID();
        User active = verifiedUser(userId, "u@example.com");
        when(userRepository.findById(userId)).thenReturn(Optional.of(active));
        when(restaurantProfileRepository.existsByUserId(userId)).thenReturn(false);
        when(applicationRepository.existsByUserIdAndStatus(userId, ApplicationStatus.PENDING_APPROVAL)).thenReturn(true);

        assertThatThrownBy(() -> service.submitApplication(userId, sampleReq()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("APPLICATION_ALREADY_PENDING"));
    }

    @Test
    void approveAtomicallyUpdatesAppGrantsRoleAndCreatesProfileWithDescription() {
        UUID appId = UUID.randomUUID();
        UUID applicantId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        User applicant = verifiedUser(applicantId, "owner@example.com");
        User admin = verifiedUser(adminId, "admin@example.com");
        RestaurantApplication app = new RestaurantApplication(
                applicant, "Spice Garden", "Fresh South Indian", "FSSAI-123", "9876543210",
                "42 Banjara Hills", new BigDecimal("17.412600"), new BigDecimal("78.448200")
        );
        ReflectionTestUtils.setField(app, "id", appId);

        when(applicationRepository.findByIdForUpdate(appId)).thenReturn(Optional.of(app));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(restaurantProfileRepository.existsByUserId(applicantId)).thenReturn(false);
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRoleRepository.findByUserIdAndRole(applicantId, RoleName.RESTAURANT)).thenReturn(Optional.empty());
        when(restaurantProfileRepository.save(any())).thenAnswer(inv -> {
            RestaurantProfile p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        ApproveRestaurantApplicationResponse res = service.approveApplication(appId, adminId);

        assertThat(res.application().status()).isEqualTo(ApplicationStatus.APPROVED);
        assertThat(res.application().reviewedBy()).isEqualTo(adminId);
        assertThat(res.restaurantId()).isNotNull();

        ArgumentCaptor<UserRole> roleCaptor = ArgumentCaptor.forClass(UserRole.class);
        verify(userRoleRepository).save(roleCaptor.capture());
        assertThat(roleCaptor.getValue().getRole()).isEqualTo(RoleName.RESTAURANT);
        assertThat(roleCaptor.getValue().isActive()).isTrue();

        ArgumentCaptor<RestaurantProfile> profileCaptor = ArgumentCaptor.forClass(RestaurantProfile.class);
        verify(restaurantProfileRepository).save(profileCaptor.capture());
        assertThat(profileCaptor.getValue().getDescription()).isEqualTo("Fresh South Indian");
    }

    @Test
    void approveRejectsAlreadyReviewedApplication() {
        UUID appId = UUID.randomUUID();
        User applicant = verifiedUser(UUID.randomUUID(), "owner@example.com");
        User admin = verifiedUser(UUID.randomUUID(), "admin@example.com");
        RestaurantApplication app = new RestaurantApplication(
                applicant, "Spice", null, null, null, "Addr", BigDecimal.ONE, BigDecimal.ONE
        );
        app.reject(admin, "Missing docs", Instant.now());
        when(applicationRepository.findByIdForUpdate(appId)).thenReturn(Optional.of(app));

        assertThatThrownBy(() -> service.approveApplication(appId, admin.getId()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("APPLICATION_ALREADY_REVIEWED"));
    }

    @Test
    void rejectSetsReasonWithoutGrantingRoleOrProfile() {
        UUID appId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        User applicant = verifiedUser(UUID.randomUUID(), "owner@example.com");
        User admin = verifiedUser(adminId, "admin@example.com");
        RestaurantApplication app = new RestaurantApplication(
                applicant, "Spice", null, null, null, "Addr", BigDecimal.ONE, BigDecimal.ONE
        );
        when(applicationRepository.findByIdForUpdate(appId)).thenReturn(Optional.of(app));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        RestaurantApplicationResponse res = service.rejectApplication(
                appId, adminId, new RejectRestaurantApplicationRequest("Invalid address")
        );

        assertThat(res.status()).isEqualTo(ApplicationStatus.REJECTED);
        assertThat(res.rejectionReason()).isEqualTo("Invalid address");
        verify(userRoleRepository, never()).save(any());
        verify(restaurantProfileRepository, never()).save(any());
    }

    @Test
    void adminListApproveAndRejectReturnApplicantIdentityAndPreservePagination() {
        UUID appId = UUID.randomUUID();
        UUID applicantId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        User applicant = new User("meera@example.com", "super-secret-hash", "Meera Nair", "+91 90000 00201");
        applicant.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(applicant, "id", applicantId);

        User admin = verifiedUser(adminId, "admin@example.com");
        RestaurantApplication app = new RestaurantApplication(
                applicant, "Spice Courtyard", "Coastal dishes", "FSSAI-1", "+91 40 2355 0000",
                "Plot 42, Hyderabad", new BigDecimal("17.415"), new BigDecimal("78.448")
        );
        ReflectionTestUtils.setField(app, "id", appId);

        PageRequest pageable = PageRequest.of(0, 10);
        when(applicationRepository.findByStatusOrderByCreatedAtAsc(ApplicationStatus.PENDING_APPROVAL, pageable))
                .thenReturn(new PageImpl<>(List.of(app), pageable, 1));

        PageResponse<AdminRestaurantApplicationResponse> page =
                service.listForAdminWithApplicant(ApplicationStatus.PENDING_APPROVAL, 0, 10);

        assertThat(page.totalElements()).isEqualTo(1);
        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(10);
        AdminRestaurantApplicationResponse item = page.content().get(0);
        assertThat(item.applicantName()).isEqualTo("Meera Nair");
        assertThat(item.applicantEmail()).isEqualTo("meera@example.com");
        assertThat(item.applicantPhone()).isEqualTo("+91 90000 00201");
        assertThat(item.contactPhone()).isEqualTo("+91 40 2355 0000");

        when(applicationRepository.findByIdForUpdate(appId)).thenReturn(Optional.of(app));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(restaurantProfileRepository.existsByUserId(applicantId)).thenReturn(false);
        when(applicationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRoleRepository.findByUserIdAndRole(applicantId, RoleName.RESTAURANT)).thenReturn(Optional.empty());
        when(restaurantProfileRepository.save(any())).thenAnswer(inv -> {
            RestaurantProfile p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        AdminApproveRestaurantApplicationResponse approved = service.approveApplicationForAdmin(appId, adminId);
        assertThat(approved.application().applicantName()).isEqualTo("Meera Nair");
        assertThat(approved.application().applicantEmail()).isEqualTo("meera@example.com");
        assertThat(approved.application().status()).isEqualTo(ApplicationStatus.APPROVED);
        assertThat(approved.restaurantId()).isNotNull();
    }

    @Test
    void listMyApplicationsReturnsOnlyRequestedApplicantsRecords() {
        UUID aliceId = UUID.randomUUID();
        User alice = verifiedUser(aliceId, "alice@example.com");
        RestaurantApplication aliceApp = new RestaurantApplication(
                alice, "Alice Kitchen", null, null, null, "Addr", BigDecimal.ONE, BigDecimal.ONE
        );
        when(applicationRepository.findByUserIdOrderByCreatedAtDesc(aliceId)).thenReturn(List.of(aliceApp));

        List<RestaurantApplicationResponse> mine = service.listMyApplications(aliceId);
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).userId()).isEqualTo(aliceId);
        verify(applicationRepository).findByUserIdOrderByCreatedAtDesc(aliceId);
    }

    private User verifiedUser(UUID id, String email) {
        User u = new User(email, "hash", "Test User", null);
        u.markActiveAndVerified(Instant.now());
        assertThat(u.getStatus()).isEqualTo(UserStatus.ACTIVE);
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }
}
