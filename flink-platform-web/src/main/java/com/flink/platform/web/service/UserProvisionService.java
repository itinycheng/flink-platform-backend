package com.flink.platform.web.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.flink.platform.common.enums.UserStatus;
import com.flink.platform.common.model.UserRoles;
import com.flink.platform.dao.entity.User;
import com.flink.platform.dao.entity.Workspace;
import com.flink.platform.dao.entity.config.WorkspaceConfig;
import com.flink.platform.dao.service.UserService;
import com.flink.platform.dao.service.WorkspaceService;
import com.flink.platform.web.config.auth.SsoUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static com.flink.platform.common.enums.Role.DEVELOPER;
import static com.flink.platform.common.enums.Status.ENABLE;
import static com.flink.platform.common.enums.WorkspaceType.PERSONAL;

/** Creates accounts and their Personal workspaces. */
@Slf4j
@Service
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class UserProvisionService {

    private final UserService userService;

    private final WorkspaceService workspaceService;

    @Transactional
    public Long createUserAndPersonalWorkspace(User user) {
        userService.save(user);
        var personal = getOrCreatePersonalWorkspace(user.getId());
        grantPersonalRole(user, personal);
        return user.getId();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long provision(SsoUser ssoUser) {
        // Lookup existed user by externalId or username
        var user = userService.getOne(new QueryWrapper<User>()
                .lambda()
                .select(User::getId, User::getExternalId, User::getUsername)
                .eq(User::getExternalId, ssoUser.externalId())
                .last("limit 1"));
        if (user == null) {
            user = userService.getOne(new QueryWrapper<User>()
                    .lambda()
                    .select(User::getId, User::getExternalId, User::getUsername)
                    .eq(User::getUsername, ssoUser.username())
                    .last("limit 1"));
        }

        if (user != null) {
            if (!ssoUser.username().equals(user.getUsername())
                    || !ssoUser.externalId().equals(user.getExternalId())) {
                user.setUsername(ssoUser.username());
                user.setExternalId(ssoUser.externalId());
                userService.updateById(user);
            }
            return user.getId();
        }

        // first login, create new user
        user = new User();
        user.setExternalId(ssoUser.externalId());
        user.setUsername(ssoUser.username());
        user.setEmail(ssoUser.email());
        user.setStatus(UserStatus.NORMAL);
        user.setRoles(new UserRoles());
        var userId = createUserAndPersonalWorkspace(user);
        log.info("Auto-provisioned user: {}", ssoUser);
        return userId;
    }

    private Workspace getOrCreatePersonalWorkspace(long ownerId) {
        var workspace = workspaceService.getPersonalWorkspace(ownerId);
        if (workspace != null) {
            return workspace;
        }

        workspace = new Workspace();
        workspace.setName("Personal-" + ownerId);
        workspace.setType(PERSONAL);
        workspace.setOwnerId(ownerId);
        workspace.setConfig(new WorkspaceConfig());
        workspace.setStatus(ENABLE);
        workspaceService.save(workspace);
        return workspace;
    }

    private void grantPersonalRole(User user, Workspace personalWorkspace) {
        var roles = user.getRoles();
        if (roles.getWorkspaces().get(personalWorkspace.getId()) == DEVELOPER) {
            return;
        }

        var grant = new UserRoles();
        grant.setWorkspaces(Map.of(personalWorkspace.getId(), DEVELOPER));
        roles.merge(grant);

        var update = new User();
        update.setId(user.getId());
        update.setRoles(roles);
        userService.updateById(update);
        user.setRoles(roles);
    }
}
