package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.dto.AdminUserForms;
import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.dto.ProfileForms;
import com.gdou.ferry.dto.UserView;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserServiceTest {

    private UserRepository userRepository;
    private PasswordEncoder encoder;
    private UserService userService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        encoder = new BCryptPasswordEncoder();
        userService = new UserService(userRepository, encoder);
    }

    @Test
    void registerHashesPasswordAndDefaultsToPassenger() {
        when(userRepository.existsByUsername("newbie")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = userService.register("newbie", "123456", "新乘客", "13800000000", "440100199505055559");

        assertEquals("newbie", saved.getUsername());
        assertEquals(Role.PASSENGER, saved.getRole());
        assertEquals(UserStatus.ACTIVE, saved.getStatus());
        assertNotEquals("123456", saved.getPassword());
        assertTrue(encoder.matches("123456", saved.getPassword()));
    }

    @Test
    void registerNormalizesLowercaseXAndPhoneWhitespace() {
        when(userRepository.existsByUsername("newbie")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = userService.register(
                "newbie", "123456", "新乘客", " 13800000000 ", " 44010019900101100x ");

        assertEquals("13800000000", saved.getPhone());
        assertEquals("44010019900101100X", saved.getIdCard());
    }

    @Test
    void registerRejectsUnsupportedPhoneAndInvalidIdCardChecksum() {
        when(userRepository.existsByUsername("newbie")).thenReturn(false);

        BizException phoneError = assertThrows(BizException.class,
                () -> userService.register("newbie", "123456", "新乘客",
                        "12012345678", "440100199001010015"));
        BizException idCardError = assertThrows(BizException.class,
                () -> userService.register("newbie", "123456", "新乘客",
                        "13800000000", "440101199001011234"));

        assertEquals(ErrorCodes.VALIDATION_ERROR, phoneError.getCode());
        assertEquals(ErrorCodes.VALIDATION_ERROR, idCardError.getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void createUserRejectsUnsupportedPhoneAndInvalidIdCardChecksum() {
        when(userRepository.existsByUsername("staff1")).thenReturn(false);
        when(userRepository.existsByUsername("staff2")).thenReturn(false);

        BizException phoneError = assertThrows(BizException.class,
                () -> userService.createUser(new AdminUserForms.CreateUserRequest(
                        "staff1", "123456", "员工", "12012345678", "440100199001010015", "SELLER")));
        BizException idCardError = assertThrows(BizException.class,
                () -> userService.createUser(new AdminUserForms.CreateUserRequest(
                        "staff2", "123456", "员工", "13800000000", "440101199001011234", "SELLER")));

        assertEquals(HttpStatus.BAD_REQUEST, phoneError.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, phoneError.getCode());
        assertEquals(HttpStatus.BAD_REQUEST, idCardError.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, idCardError.getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void updateUserRejectsUnsupportedPhoneAndInvalidIdCardChecksum() {
        User target = user(2L, Role.SELLER, UserStatus.ACTIVE);
        when(userRepository.findForUpdateByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE)).thenReturn(List.of());
        when(userRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(target));

        BizException phoneError = assertThrows(BizException.class,
                () -> userService.updateUser(2L, new AdminUserForms.UpdateUserRequest(
                        null, "12012345678", null, null, null, null, null)));
        BizException idCardError = assertThrows(BizException.class,
                () -> userService.updateUser(2L, new AdminUserForms.UpdateUserRequest(
                        null, "13900000000", "440101199001011234", null, null, null, null)));

        assertEquals(ErrorCodes.VALIDATION_ERROR, phoneError.getCode());
        assertEquals(ErrorCodes.VALIDATION_ERROR, idCardError.getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void registerRejectsDuplicateUsernameWithConflict() {
        when(userRepository.existsByUsername("admin")).thenReturn(true);

        BizException e = assertThrows(BizException.class,
                () -> userService.register("admin", "123456", "重复", "13800000000", null));

        assertSame(HttpStatus.CONFLICT, e.getStatus());
        verify(userRepository, never()).save(any());
    }

    @Test
    void loadUserByUsernameThrowsWhenMissing() {
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        assertThrows(org.springframework.security.core.userdetails.UsernameNotFoundException.class,
                () -> userService.loadUserByUsername("ghost"));
    }

    @Test
    void findByIdThrowsBizExceptionWhenMissing() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        BizException e = assertThrows(BizException.class, () -> userService.findById(99L));
        assertSame(HttpStatus.BAD_REQUEST, e.getStatus());
    }

    @Test
    void searchUsersEscapesLikeWildcardsAndMapsPageView() {
        User seller = user(7L, Role.SELLER, UserStatus.ACTIVE);
        when(userRepository.searchForAdmin(eq("A!%B!_C!!"), isNull(), eq(Role.SELLER), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(seller), PageRequest.of(0, 10), 1));

        PageView<UserView> result = userService.searchUsers(
                " A%B_C! ", "  ", Role.SELLER, new PageQuery(1, 10));

        assertEquals(1, result.total());
        assertEquals(1, result.page());
        assertEquals(10, result.size());
        assertEquals(7L, result.items().getFirst().id());
        verify(userRepository).searchForAdmin(
                eq("A!%B!_C!!"), isNull(), eq(Role.SELLER), any(Pageable.class));
    }

    @Test
    void createEmployeeHashesPasswordAndSetsActive() {
        when(userRepository.existsByUsername("staff1")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = userService.createUser(new AdminUserForms.CreateUserRequest(
                " staff1 ", "123456", " 员工 ", "13800000000", "440100199001010015", "seller"));

        assertEquals("staff1", saved.getUsername());
        assertEquals(Role.SELLER, saved.getRole());
        assertEquals(UserStatus.ACTIVE, saved.getStatus());
        assertEquals("员工", saved.getName());
        assertTrue(encoder.matches("123456", saved.getPassword()));
    }

    @Test
    void createUserRejectsDuplicateUsername() {
        when(userRepository.existsByUsername("staff1")).thenReturn(true);

        BizException e = assertThrows(BizException.class,
                () -> userService.createUser(new AdminUserForms.CreateUserRequest(
                        "staff1", "123456", "员工", "13800000000", "440100199001010015", "ADMIN")));

        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals(ErrorCodes.USERNAME_EXISTS, e.getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void createUserRejectsPassengerRole() {
        BizException e = assertThrows(BizException.class,
                () -> userService.createUser(new AdminUserForms.CreateUserRequest(
                        "staff1", "123456", "员工", "13800000000", "440100199001010015", "PASSENGER")));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, e.getCode());
    }

    @Test
    void updateUserChangesOnlyEditableFieldsAndPromotesRole() {
        User target = user(2L, Role.SELLER, UserStatus.ACTIVE);
        String originalUsername = target.getUsername();
        String originalPassword = target.getPassword();
        when(userRepository.findForUpdateByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE)).thenReturn(List.of());
        when(userRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(target));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = userService.updateUser(2L, new AdminUserForms.UpdateUserRequest(
                "新姓名", "13900000000", "440100199001010023", Role.ADMIN,
                null, null, null));

        assertEquals("新姓名", saved.getName());
        assertEquals("13900000000", saved.getPhone());
        assertEquals("440100199001010023", saved.getIdCard());
        assertEquals(Role.ADMIN, saved.getRole());
        assertEquals(originalUsername, saved.getUsername());
        assertEquals(originalPassword, saved.getPassword());
        assertEquals(UserStatus.ACTIVE, saved.getStatus());
        assertEquals(1, saved.getAuthVersion());
    }

    @Test
    void updateUserRejectsLastActiveAdminDemotion() {
        User admin = user(1L, Role.ADMIN, UserStatus.ACTIVE);
        when(userRepository.findForUpdateByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE))
                .thenReturn(List.of(admin));
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(admin));

        BizException e = assertThrows(BizException.class,
                () -> userService.updateUser(1L, new AdminUserForms.UpdateUserRequest(
                        null, null, null, Role.SELLER, null, null, null)));

        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals(ErrorCodes.LAST_ADMIN, e.getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void changeStatusRejectsLastActiveAdminDisable() {
        User admin = user(1L, Role.ADMIN, UserStatus.ACTIVE);
        when(userRepository.findForUpdateByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE))
                .thenReturn(List.of(admin));
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(admin));

        BizException e = assertThrows(BizException.class,
                () -> userService.changeStatus(1L, UserStatus.DISABLED));

        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals(ErrorCodes.LAST_ADMIN, e.getCode());
    }

    @Test
    void changeStatusEnablesDisabledUser() {
        User seller = user(2L, Role.SELLER, UserStatus.DISABLED);
        when(userRepository.findForUpdateByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE)).thenReturn(List.of());
        when(userRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(seller));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = userService.changeStatus(2L, UserStatus.ACTIVE);

        assertEquals(UserStatus.ACTIVE, saved.getStatus());
        assertEquals(1, saved.getAuthVersion());
    }

    @Test
    void resetPasswordHashesNewPassword() {
        User seller = user(2L, Role.SELLER, UserStatus.ACTIVE);
        when(userRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(seller));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = userService.resetPassword(2L, "new-password");

        assertTrue(encoder.matches("new-password", saved.getPassword()));
        assertEquals(1, saved.getAuthVersion());
    }

    @Test
    void updateProfileChangesNameAndPhoneOnly() {
        User seller = user(2L, Role.SELLER, UserStatus.ACTIVE);
        String originalRole = seller.getRole().name();
        String originalIdCard = seller.getIdCard();
        when(userRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(seller));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = userService.updateProfile(2L,
                new ProfileForms.UpdateProfileRequest("新姓名", " 13900000000 ", null, null, null, null, null));

        assertEquals("新姓名", saved.getName());
        assertEquals("13900000000", saved.getPhone());
        assertEquals(originalRole, saved.getRole().name());
        assertEquals(originalIdCard, saved.getIdCard());
    }

    @Test
    void updateProfileRejectsUnsupportedPhoneSegment() {
        User seller = user(2L, Role.SELLER, UserStatus.ACTIVE);
        when(userRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(seller));

        BizException exception = assertThrows(BizException.class,
                () -> userService.updateProfile(2L,
                        new ProfileForms.UpdateProfileRequest(null, "12012345678", null, null, null, null, null)));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, exception.getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void changePasswordRejectsIncorrectOldPassword() {
        User user = user(1L, Role.PASSENGER, UserStatus.ACTIVE);
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(user));

        BizException e = assertThrows(BizException.class,
                () -> userService.changePassword(1L, "wrong-old", "new-password"));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals(ErrorCodes.OLD_PASSWORD_INCORRECT, e.getCode());
    }

    @Test
    void changePasswordStoresNewHash() {
        User user = user(1L, Role.PASSENGER, UserStatus.ACTIVE);
        String oldHash = user.getPassword();
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(user));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = userService.changePassword(1L, "123456", "new-password");

        assertNotEquals(oldHash, saved.getPassword());
        assertTrue(encoder.matches("new-password", saved.getPassword()));
        assertEquals(1, saved.getAuthVersion());
    }

    @Test
    void createUserRejectsMultibytePasswordBeyondBcryptLimit() {
        when(userRepository.existsByUsername("staff1")).thenReturn(false);

        BizException e = assertThrows(BizException.class,
                () -> userService.createUser(new AdminUserForms.CreateUserRequest(
                        "staff1", "中".repeat(25), "员工", "13800000000",
                        "440100199001010015", "SELLER")));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, e.getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void createUserRejectsIdCardThatIsShortAfterTrim() {
        when(userRepository.existsByUsername("staff1")).thenReturn(false);

        BizException e = assertThrows(BizException.class,
                () -> userService.createUser(new AdminUserForms.CreateUserRequest(
                        "staff1", "123456", "员工", "13800000000",
                        "44030119900101001 ", "SELLER")));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, e.getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void registerRejectsNameLongerThanFiftyCharacters() {
        when(userRepository.existsByUsername("newbie")).thenReturn(false);

        BizException e = assertThrows(BizException.class,
                () -> userService.register("newbie", "123456", "张".repeat(51),
                        "13800000000", "440100199505055559"));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, e.getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void registerMapsConcurrentDuplicateKeyToUsernameExists() {
        when(userRepository.existsByUsername("raceuser")).thenReturn(false);
        SQLException sqlEx = new SQLException("Duplicate entry 'raceuser' for key 'user.username'", "23000", 1062);
        when(userRepository.save(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate", sqlEx));

        BizException e = assertThrows(BizException.class,
                () -> userService.register("raceuser", "123456", "并发乘客",
                        "13800000000", "440100199505055559"));

        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals(ErrorCodes.USERNAME_EXISTS, e.getCode());
    }

    @Test
    void createUserMapsConcurrentDuplicateKeyToUsernameExists() {
        when(userRepository.existsByUsername("racestaff")).thenReturn(false);
        SQLException sqlEx = new SQLException("Duplicate entry 'racestaff' for key 'user.username'", "23000", 1062);
        when(userRepository.save(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate", sqlEx));

        BizException e = assertThrows(BizException.class,
                () -> userService.createUser(new AdminUserForms.CreateUserRequest(
                        "racestaff", "123456", "并发员工", "13800000000",
                        "440100199001010015", "SELLER")));

        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals(ErrorCodes.USERNAME_EXISTS, e.getCode());
    }

    @Test
    void registerPropagatesNonDuplicateIntegrityViolation() {
        when(userRepository.existsByUsername("badrow")).thenReturn(false);
        SQLException sqlEx = new SQLException("Column 'phone' cannot be null", "23000", 1048);
        DataIntegrityViolationException origin = new DataIntegrityViolationException("not null", sqlEx);
        when(userRepository.save(any(User.class))).thenThrow(origin);

        DataIntegrityViolationException thrown = assertThrows(DataIntegrityViolationException.class,
                () -> userService.register("badrow", "123456", "异常行",
                        "13800000000", "440100199505055559"));

        assertSame(origin, thrown);
    }

    private User user(Long id, Role role, UserStatus status) {
        User user = new User();
        user.setId(id);
        user.setUsername("user" + id);
        user.setPassword(encoder.encode("123456"));
        user.setName("测试用户");
        user.setPhone("13800000000");
        user.setIdCard("440100199001010015");
        user.setRole(role);
        user.setStatus(status);
        return user;
    }
}
