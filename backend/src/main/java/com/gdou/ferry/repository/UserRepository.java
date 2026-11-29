package com.gdou.ferry.repository;

import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsername(String username);

    boolean existsByUsername(String username);

    List<User> findAllByIdInOrderByIdAsc(Collection<Long> ids);

    List<User> findAllByRoleOrderByIdAsc(Role role);

    /**
     * 管理员用户列表。搜索词由服务层转义，精确角色筛选可为空。
     */
    @Query("select u from User u where "
            + "(:username is null or u.username like concat('%', :username, '%') escape '!') and "
            + "(:name is null or u.name like concat('%', :name, '%') escape '!') and "
            + "(:role is null or u.role = :role)")
    Page<User> searchForAdmin(@Param("username") String username,
                              @Param("name") String name,
                              @Param("role") Role role,
                              Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);

    /**
     * 锁定所有当前启用管理员。最后管理员校验必须先锁这组行，避免两个管理员
     * 同时被降级或禁用后都以为还有其他管理员。
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.role = :role and u.status = :status order by u.id")
    List<User> findForUpdateByRoleAndStatus(@Param("role") Role role,
                                            @Param("status") UserStatus status);
}
