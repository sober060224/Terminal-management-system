package com.gdou.ferry.service;

import com.gdou.ferry.dto.UserReference;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:user-directory;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class UserDirectoryJpaRepositoryTest {

    @Autowired
    private UserRepository userRepository;

    @Test
    void batchLookupReturnsOnlyRequestedUsersSortedById() {
        User active = save("active-seller", Role.SELLER, UserStatus.ACTIVE);
        User disabled = save("disabled-seller", Role.SELLER, UserStatus.DISABLED);
        save("unrequested-pending", Role.SELLER, UserStatus.PENDING);
        save("other-passenger", Role.PASSENGER, UserStatus.ACTIVE);

        UserDirectoryService directory = new UserDirectoryService(userRepository);
        List<Long> requestedIds = List.of(disabled.getId(), active.getId());

        assertEquals(List.of(active.getId(), disabled.getId()),
                directory.findAllByIds(requestedIds).stream()
                        .map(UserReference::id)
                        .toList());
    }

    @Test
    void roleLookupReturnsOnlySellersIncludingNonActive() {
        User active = save("active-seller", Role.SELLER, UserStatus.ACTIVE);
        User disabled = save("disabled-seller", Role.SELLER, UserStatus.DISABLED);
        User pending = save("pending-seller", Role.SELLER, UserStatus.PENDING);
        User rejected = save("rejected-seller", Role.SELLER, UserStatus.REJECTED);
        save("passenger", Role.PASSENGER, UserStatus.ACTIVE);
        save("admin", Role.ADMIN, UserStatus.ACTIVE);

        UserDirectoryService directory = new UserDirectoryService(userRepository);

        assertEquals(List.of(active.getId(), disabled.getId(), pending.getId(), rejected.getId()),
                directory.findByRole(Role.SELLER).stream()
                        .map(UserReference::id)
                        .toList());
    }

    @Test
    void adminSearchPaginatesInDatabase() {
        save("seller-a", Role.SELLER, UserStatus.ACTIVE);
        save("seller-b", Role.SELLER, UserStatus.ACTIVE);
        save("seller-c", Role.SELLER, UserStatus.ACTIVE);

        var result = userRepository.searchForAdmin(
                null, null, Role.SELLER, PageRequest.of(1, 1, Sort.by(Sort.Direction.DESC, "id")));

        assertEquals(3, result.getTotalElements());
        assertEquals(1, result.getContent().size());
        assertEquals(3, result.getTotalPages());
    }
    private User save(String username, Role role, UserStatus status) {
        User user = new User();
        user.setUsername(username);
        user.setPassword("hashed-password");
        user.setName(username);
        user.setPhone("13800138000");
        user.setIdCard("440100199001010015");
        user.setRole(role);
        user.setStatus(status);
        return userRepository.saveAndFlush(user);
    }

    @Test
    void adminSearchFiltersBySubstringAndRole() {
        User seller = save("alice-seller", Role.SELLER, UserStatus.ACTIVE);
        save("alice-passenger", Role.PASSENGER, UserStatus.ACTIVE);
        save("bob-seller", Role.SELLER, UserStatus.ACTIVE);

        var result = userRepository.searchForAdmin("alice", null, Role.SELLER, PageRequest.of(0, 10));

        assertEquals(1, result.getTotalElements());
        assertEquals(seller.getId(), result.getContent().getFirst().getId());
    }
}
