package com.nexushr.employee;

import com.nexushr.audit.service.AuditService;
import com.nexushr.common.exception.BusinessRuleViolationException;
import com.nexushr.common.exception.DuplicateResourceException;
import com.nexushr.common.exception.ResourceNotFoundException;
import com.nexushr.employee.dto.EmployeeCreateRequest;
import com.nexushr.employee.dto.EmployeeResponse;
import com.nexushr.employee.dto.EmployeeUpdateRequest;
import com.nexushr.employee.entity.Role;
import com.nexushr.employee.entity.User;
import com.nexushr.employee.entity.UserStatus;
import com.nexushr.employee.mapper.EmployeeMapper;
import com.nexushr.employee.repository.DepartmentRepository;
import com.nexushr.employee.repository.RoleRepository;
import com.nexushr.employee.repository.UserRepository;
import com.nexushr.employee.service.impl.EmployeeServiceImpl;
import com.nexushr.storage.service.FileStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmployeeServiceImplTest {

    @Mock private UserRepository userRepository;
    @Mock private DepartmentRepository departmentRepository;
    @Mock private RoleRepository roleRepository;
    @Mock private EmployeeMapper employeeMapper;
    @Mock private AuditService auditService;
    @Mock private FileStorageService fileStorageService;

    @InjectMocks
    private EmployeeServiceImpl employeeService;

    private Role employeeRole;

    @BeforeEach
    void setUp() {
        employeeRole = new Role(UUID.randomUUID(), "EMPLOYEE");
    }

    @Test
    void create_throwsDuplicate_whenEmailAlreadyExists() {
        when(userRepository.existsByEmail("dup@nexushr.com")).thenReturn(true);

        EmployeeCreateRequest request = new EmployeeCreateRequest(
                "dup@nexushr.com", "Dup", "User", null, null, "Engineer", Set.of("EMPLOYEE"));

        assertThatThrownBy(() -> employeeService.create(request, UUID.randomUUID()))
                .isInstanceOf(DuplicateResourceException.class);

        verify(userRepository, never()).save(any());
    }

    @Test
    void create_throwsBusinessRuleViolation_whenRoleUnknown() {
        when(userRepository.existsByEmail("new@nexushr.com")).thenReturn(false);
        when(roleRepository.findByName("BOGUS")).thenReturn(Optional.empty());

        EmployeeCreateRequest request = new EmployeeCreateRequest(
                "new@nexushr.com", "New", "User", null, null, null, Set.of("BOGUS"));

        assertThatThrownBy(() -> employeeService.create(request, UUID.randomUUID()))
                .isInstanceOf(BusinessRuleViolationException.class);
    }

    @Test
    void create_savesUserWithPendingStatus_onValidRequest() {
        UUID actorId = UUID.randomUUID();
        when(userRepository.existsByEmail("new@nexushr.com")).thenReturn(false);
        when(roleRepository.findByName("EMPLOYEE")).thenReturn(Optional.of(employeeRole));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(employeeMapper.toResponse(any(User.class))).thenReturn(mock(EmployeeResponse.class));

        EmployeeCreateRequest request = new EmployeeCreateRequest(
                "new@nexushr.com", "New", "User", null, null, "Engineer", Set.of("EMPLOYEE"));

        employeeService.create(request, actorId);

        verify(userRepository).save(argThat(u -> u.getStatus() == UserStatus.PENDING_VERIFICATION && !u.isEmailVerified()));
        verify(auditService).record(eq(actorId), eq("CREATE"), eq("User"), any(), eq(null), eq(request));
    }

    @Test
    void update_throwsBusinessRuleViolation_whenManagerIsSelf() {
        UUID id = UUID.randomUUID();
        User user = activeUser(id);
        when(userRepository.findById(id)).thenReturn(Optional.of(user));

        EmployeeUpdateRequest request = new EmployeeUpdateRequest(null, null, null, null, null, id);

        assertThatThrownBy(() -> employeeService.update(id, request, UUID.randomUUID()))
                .isInstanceOf(BusinessRuleViolationException.class);
    }

    @Test
    void update_appliesOnlyNonNullFields() {
        UUID id = UUID.randomUUID();
        User user = activeUser(id);
        user.setPhone("111-111-1111");
        when(userRepository.findById(id)).thenReturn(Optional.of(user));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(employeeMapper.toResponse(any(User.class))).thenReturn(mock(EmployeeResponse.class));

        EmployeeUpdateRequest request = new EmployeeUpdateRequest(null, "New Address", null, null, null, null);
        employeeService.update(id, request, UUID.randomUUID());

        assertThat(user.getPhone()).isEqualTo("111-111-1111"); // untouched
        assertThat(user.getAddress()).isEqualTo("New Address"); // updated
    }

    @Test
    void changeStatus_throwsBusinessRuleViolation_onInvalidStatus() {
        assertThatThrownBy(() -> employeeService.changeStatus(UUID.randomUUID(), "NOT_A_STATUS", UUID.randomUUID()))
                .isInstanceOf(BusinessRuleViolationException.class);
    }

    @Test
    void changeStatus_updatesStatus_andRecordsAudit() {
        UUID id = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        User user = activeUser(id);
        when(userRepository.findById(id)).thenReturn(Optional.of(user));

        employeeService.changeStatus(id, "SUSPENDED", actorId);

        assertThat(user.getStatus()).isEqualTo(UserStatus.SUSPENDED);
        verify(auditService).record(eq(actorId), eq("STATUS_CHANGE"), eq("User"), eq(id), eq("ACTIVE"), eq("SUSPENDED"));
    }

    @Test
    void softDelete_setsDeletedAtAndDeactivatesStatus() {
        UUID id = UUID.randomUUID();
        User user = activeUser(id);
        when(userRepository.findById(id)).thenReturn(Optional.of(user));

        employeeService.softDelete(id, UUID.randomUUID());

        assertThat(user.getDeletedAt()).isNotNull();
        assertThat(user.getStatus()).isEqualTo(UserStatus.DEACTIVATED);
    }

    @Test
    void getById_throwsResourceNotFound_whenUserSoftDeleted() {
        UUID id = UUID.randomUUID();
        User user = activeUser(id);
        user.setDeletedAt(java.time.OffsetDateTime.now());
        when(userRepository.findById(id)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> employeeService.getById(id))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void uploadAvatar_deletesOldKey_afterSuccessfulUpload() {
        UUID id = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        User user = activeUser(id);
        user.setAvatarS3Key("avatars/old-key.png");
        when(userRepository.findById(id)).thenReturn(Optional.of(user));

        MockMultipartFile file = new MockMultipartFile("file", "avatar.png", "image/png", "fake-bytes".getBytes());
        when(fileStorageService.upload(eq("avatars/" + id), eq(file))).thenReturn("avatars/new-key.png");

        String result = employeeService.uploadAvatar(id, file, actorId);

        assertThat(result).isEqualTo("avatars/new-key.png");
        assertThat(user.getAvatarS3Key()).isEqualTo("avatars/new-key.png");
        verify(fileStorageService).delete("avatars/old-key.png");
    }

    private User activeUser(UUID id) {
        return User.builder()
                .id(id)
                .email("jane@nexushr.com")
                .firstName("Jane")
                .lastName("Doe")
                .status(UserStatus.ACTIVE)
                .emailVerified(true)
                .roles(Set.of(employeeRole))
                .build();
    }
}
