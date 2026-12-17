package com.flink.platform.dao.service;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.flink.platform.common.model.UserRoles;
import com.flink.platform.dao.entity.User;
import com.flink.platform.dao.entity.Workspace;
import com.flink.platform.dao.mapper.WorkspaceMapper;
import com.flink.platform.dao.query.WorkspacePageQuery;
import org.springframework.stereotype.Service;

import java.util.List;

import static com.flink.platform.common.enums.Permission.SYSTEM_MANAGE;
import static com.flink.platform.common.enums.Status.DELETED;
import static com.flink.platform.common.enums.WorkspaceType.PERSONAL;
import static com.flink.platform.common.enums.WorkspaceType.SHARED;
import static org.apache.commons.lang3.StringUtils.isNotEmpty;

/** Workspace service. */
@DS("master_platform")
@Service
public class WorkspaceService extends ServiceImpl<WorkspaceMapper, Workspace> {

    public IPage<Workspace> pageDetails(WorkspacePageQuery query, UserRoles userRoles) {
        var result = new Page<Workspace>(query.getPage(), query.getSize());
        var workspaceIds = userRoles.getWorkspaces().keySet();
        var isSysManager = userRoles.hasGlobalPermission(SYSTEM_MANAGE);
        if (!isSysManager && workspaceIds.isEmpty()) {
            return result;
        }

        var status = query.getStatus();
        var wrapper = new LambdaQueryWrapper<Workspace>()
                .like(isNotEmpty(query.getName()), Workspace::getName, query.getName())
                .eq(status != null, Workspace::getStatus, status)
                .ne(status == null, Workspace::getStatus, DELETED)
                .in(!isSysManager, Workspace::getId, workspaceIds);
        return page(result, wrapper);
    }

    public List<Workspace> listSelectable(User user) {
        var roles = user.getRoles();
        var ids = roles.getWorkspaces().keySet();
        var systemManager = roles.hasGlobalPermission(SYSTEM_MANAGE);
        if (!systemManager && ids.isEmpty()) {
            return List.of();
        }

        if (systemManager) {
            return list(new QueryWrapper<Workspace>()
                    .lambda()
                    .ne(Workspace::getStatus, DELETED)
                    .and(scope -> scope.eq(Workspace::getType, SHARED)
                            .or(!ids.isEmpty(), personal -> personal.eq(Workspace::getType, PERSONAL)
                                    .eq(Workspace::getOwnerId, user.getId())
                                    .in(Workspace::getId, ids)))
                    .orderByAsc(Workspace::getType, Workspace::getId));
        }

        return list(new QueryWrapper<Workspace>()
                .lambda()
                .in(Workspace::getId, ids)
                .ne(Workspace::getStatus, DELETED)
                .orderByAsc(Workspace::getType, Workspace::getId));
    }

    public Workspace getPersonalWorkspace(Long ownerId) {
        return getOne(new QueryWrapper<Workspace>()
                .lambda()
                .eq(Workspace::getOwnerId, ownerId)
                .eq(Workspace::getType, PERSONAL));
    }
}
