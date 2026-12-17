package com.flink.platform.web.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.flink.platform.common.model.UserRoles;
import com.flink.platform.dao.entity.User;
import com.flink.platform.dao.entity.Workspace;
import com.flink.platform.dao.service.UserService;
import com.flink.platform.dao.service.WorkspaceService;
import com.flink.platform.web.config.auth.SsoUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import static com.flink.platform.common.enums.WorkspaceType.PERSONAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserProvisionServiceTest {

    private final UserService users = mock(UserService.class);
    private final WorkspaceService workspaces = mock(WorkspaceService.class);
    private final UserProvisionService service = new UserProvisionService(users, workspaces);

    @BeforeAll
    static void initializeUserMapperMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), User.class);
    }

    @Test
    void createsPersonalUsingTheNewAccountId() {
        var user = new User();
        user.setRoles(new UserRoles());
        when(users.save(user)).thenAnswer(call -> {
            user.setId(27L);
            return true;
        });
        when(workspaces.save(any(Workspace.class))).thenAnswer(call -> {
            Workspace workspace = call.getArgument(0);
            workspace.setId(101L);
            return true;
        });

        assertEquals(27L, service.createUserAndPersonalWorkspace(user));

        var created = ArgumentCaptor.forClass(Workspace.class);
        verify(workspaces).save(created.capture());
        assertEquals(27L, created.getValue().getOwnerId());
        assertEquals("Personal-27", created.getValue().getName());
        assertEquals(PERSONAL, created.getValue().getType());
    }

    @Test
    void firstSsoLoginCreatesTheAccountsPersonalWorkspace() {
        when(users.save(any(User.class))).thenAnswer(call -> {
            User user = call.getArgument(0);
            user.setId(28L);
            return true;
        });
        when(workspaces.save(any(Workspace.class))).thenAnswer(call -> {
            Workspace workspace = call.getArgument(0);
            workspace.setId(101L);
            return true;
        });

        assertEquals(28L, service.provision(new SsoUser("idp-28", "new-user", null)));

        var created = ArgumentCaptor.forClass(Workspace.class);
        verify(workspaces).save(created.capture());
        assertEquals(28L, created.getValue().getOwnerId());
        assertEquals(PERSONAL, created.getValue().getType());
    }

    @Test
    void existingSsoLoginLeavesPersonalProvisioningToTheBackfill() {
        var user = new User();
        user.setId(28L);
        user.setExternalId("idp-28");
        user.setUsername("existing-user");
        when(users.getOne(any())).thenReturn(user);

        assertEquals(28L, service.provision(new SsoUser("idp-28", "existing-user", null)));

        verifyNoInteractions(workspaces);
    }

    @Test
    void reportsPersonalNameCollisionDuringAccountCreation() {
        var user = new User();
        user.setRoles(new UserRoles());
        when(users.save(user)).thenAnswer(call -> {
            user.setId(27L);
            return true;
        });
        when(workspaces.save(any(Workspace.class))).thenThrow(new DuplicateKeyException("name"));

        assertThrows(DuplicateKeyException.class, () -> service.createUserAndPersonalWorkspace(user));
    }
}
