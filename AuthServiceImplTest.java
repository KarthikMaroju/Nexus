package com.nexushr.auth;

import com.nexushr.auth.dto.*;
import com.nexushr.auth.entity.RefreshToken;
import com.nexushr.auth.entity.VerificationToken;
import com.nexushr.auth.entity.VerificationTokenType;
import com.nexushr.auth.repository.RefreshTokenRepository;
import com.nexushr.auth.repository.VerificationTokenRepository;
import com.nexushr.auth.service.impl.AuthServiceImpl;
import com.nexushr.common.exception.AccountLockedException;
import com.nexushr.common.exception.DuplicateResourceException;
import com.nexushr.common.exception.InvalidCredentialsException;
import com.nexushr.common.exception.InvalidTokenException;
import com.nexushr.employee.entity.Role;
import com.nexushr.employee.entity.User;
import com.nexushr.employee.entity.UserStatus;
import com.nexushr.employee.repository.RoleRepository;
import com.nexushr.employee.repository.UserRepository;
import com.nexushr.notification.service.EmailService;
import com.nexushr.security.JwtProvider;
import com.nexushr.security.TokenHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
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
class AuthServiceImplTest {

    @Mock private UserRepository userRepository;
    @Mock private RoleRepository roleRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private VerificationTokenRepository verificationTokenRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtProvider jwtProvider;
    @Mock private EmailService emailService;

    private TokenHasher tokenHasher;

    @InjectMocks
    private AuthServiceImpl authService;

    private Role employeeRole;

    @BeforeEach
    void setUp() {
        tokenHasher = new TokenHasher();
        ReflectionTestUtils.setField(authService, "tokenHasher", tokenHasher);
        ReflectionTestUtils.setField(authService, "refreshTokenTtlDays", 7L);
        ReflectionTestUtils.setField(authService, "accessTokenTtlMinutes", 15L);
        ReflectionTestUtils.setField(authService, "verifyEmailBaseUrl", "http://localhost:5173/verify-email");
        ReflectionTestUtils.setField(authService, "resetPasswordBaseUrl", "http://localhost:5173/reset-password");

        employeeRole = new Role(UUID.randomUUID(), "EMPLOYEE");
    }

    @Test
    void register_throwsDuplicateResourceException_whenEmailAlreadyExists() {
        when(userRepository.existsByEmail("jane@nexushr.com")).thenReturn(true);

        RegisterRequest request = new RegisterRequest("jane@nexushr.com", "Str0ng!Pass1", "Jane", "Doe");

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(DuplicateResourceException.class);

        verify(userRepository, never()).save(any());
    }

    @Test
    void register_savesUserAndSendsVerificationEmail_whenEmailIsNew() {
        when(userRepository.existsByEmail("new@nexushr.com")).thenReturn(false);
        when(roleRepository.findByName("EMPLOYEE")).thenReturn(Optional.of(employeeRole));
        when(passwordEncoder.encode("Str0ng!Pass1")).thenReturn("hashed");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        RegisterRequest request = new RegisterRequest("new@nexushr.com", "Str0ng!Pass1", "New", "User");
        authService.register(request);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(UserStatus.PENDING_VERIFICATION);
        assertThat(captor.getValue().isEmailVerified()).isFalse();

        verify(verificationTokenRepository).save(any(VerificationToken.class));
        verify(emailService).sendVerificationEmail(eq("new@nexushr.com"), eq("New"), anyString());
    }

    @Test
    void login_throwsInvalidCredentials_whenUserNotFound() {
        when(userRepository.findByEmailAndDeletedAtIsNull("ghost@nexushr.com")).thenReturn(Optional.empty());

        LoginRequest request = new LoginRequest("ghost@nexushr.com", "whatever");

        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void login_throwsAccountLocked_whenLockedUntilInFuture() {
        User user = activeUser();
        user.setLockedUntil(OffsetDateTime.now().plusMinutes(10));
        when(userRepository.findByEmailAndDeletedAtIsNull(user.getEmail())).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(new LoginRequest(user.getEmail(), "irrelevant")))
                .isInstanceOf(AccountLockedException.class);
    }

    @Test
    void login_incrementsFailedAttempts_andLocksAccountAfterFiveFailures() {
        User user = activeUser();
        user.setFailedLoginAttempts((short) 4);
        when(userRepository.findByEmailAndDeletedAtIsNull(user.getEmail())).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrongPassword", user.getPasswordHash())).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest(user.getEmail(), "wrongPassword")))
                .isInstanceOf(InvalidCredentialsException.class);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertThat(captor.getValue().getFailedLoginAttempts()).isEqualTo((short) 5);
        assertThat(captor.getValue().getLockedUntil()).isNotNull();
    }

    @Test
    void login_returnsTokenPair_onValidCredentials() {
        User user = activeUser();
        when(userRepository.findByEmailAndDeletedAtIsNull(user.getEmail())).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("correctPassword", user.getPasswordHash())).thenReturn(true);
        when(jwtProvider.generateAccessToken(eq(user.getId()), eq(user.getEmail()), anyList()))
                .thenReturn("access-token-value");
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthResponse response = authService.login(new LoginRequest(user.getEmail(), "correctPassword"));

        assertThat(response.accessToken()).isEqualTo("access-token-value");
        assertThat(response.refreshToken()).isNotBlank();
        assertThat(response.accessTokenExpiresInSeconds()).isEqualTo(15 * 60);
    }

    @Test
    void refresh_throwsInvalidToken_whenTokenNotFound() {
        when(refreshTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refresh(new RefreshRequest("some-raw-token")))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void refresh_throwsInvalidToken_whenTokenIsExpiredOrRevoked() {
        User user = activeUser();
        RefreshToken expired = RefreshToken.builder()
                .id(UUID.randomUUID())
                .user(user)
                .tokenHash(tokenHasher.sha256("raw-token"))
                .expiresAt(OffsetDateTime.now().minusDays(1))
                .revoked(false)
                .build();
        when(refreshTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> authService.refresh(new RefreshRequest("raw-token")))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void verifyEmail_activatesUser_whenTokenValid() {
        User user = activeUser();
        user.setEmailVerified(false);
        user.setStatus(UserStatus.PENDING_VERIFICATION);

        VerificationToken token = VerificationToken.builder()
                .id(UUID.randomUUID())
                .user(user)
                .tokenHash(tokenHasher.sha256("raw-verify-token"))
                .type(VerificationTokenType.EMAIL_VERIFICATION)
                .expiresAt(OffsetDateTime.now().plusHours(1))
                .build();
        when(verificationTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.of(token));

        authService.verifyEmail("raw-verify-token");

        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        verify(verificationTokenRepository).save(token);
        assertThat(token.getUsedAt()).isNotNull();
    }

    @Test
    void verifyEmail_throwsInvalidToken_whenAlreadyUsed() {
        User user = activeUser();
        VerificationToken token = VerificationToken.builder()
                .id(UUID.randomUUID())
                .user(user)
                .tokenHash(tokenHasher.sha256("used-token"))
                .type(VerificationTokenType.EMAIL_VERIFICATION)
                .expiresAt(OffsetDateTime.now().plusHours(1))
                .usedAt(OffsetDateTime.now().minusMinutes(5))
                .build();
        when(verificationTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.of(token));

        assertThatThrownBy(() -> authService.verifyEmail("used-token"))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void forgotPassword_doesNothingSilently_whenEmailUnknown() {
        when(userRepository.findByEmailAndDeletedAtIsNull("unknown@nexushr.com")).thenReturn(Optional.empty());

        authService.forgotPassword(new ForgotPasswordRequest("unknown@nexushr.com"));

        verify(emailService, never()).sendPasswordResetEmail(anyString(), anyString(), anyString());
        verify(verificationTokenRepository, never()).save(any());
    }

    @Test
    void resetPassword_updatesPasswordAndUnlocksAccount_whenTokenValid() {
        User user = activeUser();
        user.setFailedLoginAttempts((short) 5);
        user.setLockedUntil(OffsetDateTime.now().plusMinutes(10));

        VerificationToken token = VerificationToken.builder()
                .id(UUID.randomUUID())
                .user(user)
                .tokenHash(tokenHasher.sha256("reset-token"))
                .type(VerificationTokenType.PASSWORD_RESET)
                .expiresAt(OffsetDateTime.now().plusHours(1))
                .build();
        when(verificationTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.of(token));
        when(passwordEncoder.encode("NewStr0ng!Pass1")).thenReturn("new-hashed");

        authService.resetPassword(new ResetPasswordRequest("reset-token", "NewStr0ng!Pass1"));

        assertThat(user.getPasswordHash()).isEqualTo("new-hashed");
        assertThat(user.getFailedLoginAttempts()).isEqualTo((short) 0);
        assertThat(user.getLockedUntil()).isNull();
        assertThat(token.getUsedAt()).isNotNull();
    }

    private User activeUser() {
        return User.builder()
                .id(UUID.randomUUID())
                .email("jane@nexushr.com")
                .passwordHash("bcrypt-hash")
                .firstName("Jane")
                .lastName("Doe")
                .status(UserStatus.ACTIVE)
                .emailVerified(true)
                .failedLoginAttempts((short) 0)
                .roles(Set.of(employeeRole))
                .build();
    }

    @SuppressWarnings("unchecked")
    private static <T> java.util.List<T> anyList() {
        return any(java.util.List.class);
    }
}
