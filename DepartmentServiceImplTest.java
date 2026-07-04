package com.nexushr.employee;

import com.nexushr.audit.service.AuditService;
import com.nexushr.common.exception.BusinessRuleViolationException;
import com.nexushr.common.exception.DuplicateResourceException;
import com.nexushr.common.exception.ResourceNotFoundException;
import com.nexushr.employee.dto.DepartmentRequest;
import com.nexushr.employee.dto.DepartmentResponse;
import com.nexushr.employee.entity.Department;
import com.nexushr.employee.mapper.DepartmentMapper;
import com.nexushr.employee.repository.DepartmentRepository;
import com.nexushr.employee.repository.UserRepository;
import com.nexushr.employee.service.impl.DepartmentServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DepartmentServiceImplTest {

    @Mock private DepartmentRepository departmentRepository;
    @Mock private UserRepository userRepository;
    @Mock private DepartmentMapper departmentMapper;
    @Mock private AuditService auditService;

    @InjectMocks
    private DepartmentServiceImpl departmentService;

    @Test
    void create_throwsDuplicate_whenNameAlreadyExists() {
        when(departmentRepository.existsByNameIgnoreCase("Engineering")).thenReturn(true);

        assertThatThrownBy(() -> departmentService.create(new DepartmentRequest("Engineering"), UUID.randomUUID()))
                .isInstanceOf(DuplicateResourceException.class);

        verify(departmentRepository, never()).save(any());
    }

    @Test
    void create_savesDepartment_andRecordsAudit() {
        UUID actorId = UUID.randomUUID();
        when(departmentRepository.existsByNameIgnoreCase("Engineering")).thenReturn(false);
        Department saved = Department.builder().id(UUID.randomUUID()).name("Engineering").createdAt(OffsetDateTime.now()).build();
        when(departmentRepository.save(any(Department.class))).thenReturn(saved);
        when(departmentMapper.toResponse(any(), eq(0L)))
                .thenReturn(new DepartmentResponse(saved.getId(), "Engineering", 0, saved.getCreatedAt()));

        DepartmentResponse response = departmentService.create(new DepartmentRequest("Engineering"), actorId);

        assertThat(response.name()).isEqualTo("Engineering");
        verify(auditService).record(eq(actorId), eq("CREATE"), eq("Department"), eq(saved.getId()), isNull(), any());
    }

    @Test
    void delete_throwsBusinessRuleViolation_whenDepartmentHasActiveEmployees() {
        UUID deptId = UUID.randomUUID();
        Department department = Department.builder().id(deptId).name("Engineering").build();
        when(departmentRepository.findById(deptId)).thenReturn(Optional.of(department));
        when(userRepository.countByDepartmentIdAndDeletedAtIsNull(deptId)).thenReturn(3L);

        assertThatThrownBy(() -> departmentService.delete(deptId, UUID.randomUUID()))
                .isInstanceOf(BusinessRuleViolationException.class);

        verify(departmentRepository, never()).delete(any());
    }

    @Test
    void delete_removesDepartment_whenNoActiveEmployees() {
        UUID deptId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Department department = Department.builder().id(deptId).name("Legacy").build();
        when(departmentRepository.findById(deptId)).thenReturn(Optional.of(department));
        when(userRepository.countByDepartmentIdAndDeletedAtIsNull(deptId)).thenReturn(0L);

        departmentService.delete(deptId, actorId);

        verify(departmentRepository).delete(department);
        verify(auditService).record(eq(actorId), eq("DELETE"), eq("Department"), eq(deptId), eq("Legacy"), isNull());
    }

    @Test
    void getById_throwsResourceNotFound_whenMissing() {
        UUID id = UUID.randomUUID();
        when(departmentRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> departmentService.getById(id))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
