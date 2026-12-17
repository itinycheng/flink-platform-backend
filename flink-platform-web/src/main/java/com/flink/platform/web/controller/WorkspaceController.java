package com.flink.platform.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.flink.platform.common.constants.Constant;
import com.flink.platform.dao.entity.User;
import com.flink.platform.dao.entity.Worker;
import com.flink.platform.dao.entity.Workspace;
import com.flink.platform.dao.entity.config.WorkspaceConfig;
import com.flink.platform.dao.query.WorkspacePageQuery;
import com.flink.platform.dao.service.WorkerService;
import com.flink.platform.dao.service.WorkspaceService;
import com.flink.platform.web.annotation.RequirePermission;
import com.flink.platform.web.annotation.WorkspaceOptional;
import com.flink.platform.web.common.RequestContext;
import com.flink.platform.web.dto.ResultInfo;
import com.flink.platform.web.dto.request.WorkspaceRequest;
import lombok.RequiredArgsConstructor;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.List;

import static com.flink.platform.common.enums.Permission.SYSTEM_MANAGE;
import static com.flink.platform.common.enums.Permission.WORKSPACE_MANAGE;
import static com.flink.platform.common.enums.Permission.WORKSPACE_VIEW;
import static com.flink.platform.common.enums.ResponseStatus.ERROR_PARAMETER;
import static com.flink.platform.common.enums.ResponseStatus.USER_HAVE_NO_PERMISSION;
import static com.flink.platform.common.enums.Status.DELETED;
import static com.flink.platform.common.enums.WorkspaceType.PERSONAL;
import static com.flink.platform.common.enums.WorkspaceType.SHARED;
import static com.flink.platform.web.dto.ResultInfo.failure;
import static com.flink.platform.web.dto.ResultInfo.success;

/** Workspace controller. */
@RestController
@RequestMapping("/workspace")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class WorkspaceController {

    private final WorkspaceService workspaceService;

    private final WorkerService workerService;

    @RequirePermission(SYSTEM_MANAGE)
    @PostMapping(value = "/create")
    public ResultInfo<Workspace> create(@RequestBody WorkspaceRequest request) {
        var errorMsg = request.validateOnCreate();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var workspace = request.getWorkspace();
        workspace.setId(null);
        workspace.setType(SHARED);
        workspace.setOwnerId(null);
        workspace.setStatus(request.getStatus());
        if (workspace.getConfig() == null) {
            workspace.setConfig(new WorkspaceConfig());
        }
        workspaceService.save(workspace);
        return success(workspace);
    }

    @RequirePermission(WORKSPACE_MANAGE)
    @PostMapping(value = "/update")
    public ResultInfo<Workspace> update(
            @RequestBody WorkspaceRequest request, @RequestAttribute(Constant.SESSION_USER) User loginUser) {
        var errorMsg = request.validateOnUpdate();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var roles = loginUser.getRoles();
        if (!roles.hasGlobalPermission(SYSTEM_MANAGE) && isPersonalWorkspace(request.getId())) {
            return failure(USER_HAVE_NO_PERMISSION);
        }

        var workspace = request.getWorkspace();
        workspace.setType(null);
        workspace.setOwnerId(null);
        workspaceService.updateById(workspace);
        return success(workspace);
    }

    @RequirePermission(SYSTEM_MANAGE)
    @GetMapping(value = "/delete/{id}")
    public ResultInfo<Boolean> delete(@PathVariable Long id) {
        if (isPersonalWorkspace(id)) {
            return failure(USER_HAVE_NO_PERMISSION);
        }

        var workspace = new Workspace();
        workspace.setId(id);
        workspace.setStatus(DELETED);
        return success(workspaceService.updateById(workspace));
    }

    @RequirePermission(WORKSPACE_VIEW)
    @GetMapping(value = "/get/{id}")
    public ResultInfo<Workspace> get(@PathVariable Long id) {
        return success(workspaceService.getById(id));
    }

    @WorkspaceOptional
    @GetMapping(value = "/list")
    public ResultInfo<List<Workspace>> list(@RequestAttribute(value = Constant.SESSION_USER) User loginUser) {
        return success(workspaceService.listSelectable(loginUser));
    }

    @RequirePermission(WORKSPACE_VIEW)
    @GetMapping(value = "/page")
    public ResultInfo<IPage<Workspace>> page(
            @RequestAttribute(value = Constant.SESSION_USER) User loginUser, WorkspacePageQuery query) {
        return success(workspaceService.pageDetails(query, loginUser.getRoles()));
    }

    @RequirePermission(WORKSPACE_VIEW)
    @GetMapping(value = "/workers")
    public ResultInfo<List<Worker>> workers() {
        var workspaceId = RequestContext.requireWorkspaceId();
        var workspace = workspaceService.getById(workspaceId);
        var workerIds = workspace.getConfig().getWorkers();
        if (CollectionUtils.isEmpty(workerIds)) {
            return success(Collections.emptyList());
        }

        var list = workerService.list(
                new QueryWrapper<Worker>().lambda().in(Worker::getId, workerIds).ne(Worker::getRole, DELETED));
        return success(list);
    }

    public boolean isPersonalWorkspace(long workspaceId) {
        var workspace = workspaceService.getById(workspaceId);
        return workspace == null || workspace.getType() == PERSONAL;
    }
}
