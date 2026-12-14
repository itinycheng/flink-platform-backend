package com.flink.platform.web.controller;

import com.flink.platform.common.annotation.Auditable;
import com.flink.platform.common.enums.OperationType;
import com.flink.platform.common.util.FolderUtil;
import com.flink.platform.dao.entity.JobFolder;
import com.flink.platform.dao.service.JobFolderService;
import com.flink.platform.web.annotation.RequirePermission;
import com.flink.platform.web.common.RequestContext;
import com.flink.platform.web.dto.ResultInfo;
import com.flink.platform.web.dto.request.JobFolderRequest;
import com.flink.platform.web.dto.response.JobFolderChildren;
import com.flink.platform.web.service.JobFolderWriteService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static com.flink.platform.common.enums.EntityType.FOLDER;
import static com.flink.platform.common.enums.Permission.TASK_EDIT;
import static com.flink.platform.common.enums.Permission.TASK_VIEW;
import static com.flink.platform.common.enums.ResponseStatus.ERROR_PARAMETER;
import static com.flink.platform.common.enums.ResponseStatus.SERVICE_ERROR;
import static com.flink.platform.common.enums.Status.DELETED;
import static com.flink.platform.common.enums.Status.ENABLE;
import static com.flink.platform.common.util.FolderUtil.ROOT_PARENT_ID;
import static com.flink.platform.web.dto.ResultInfo.failure;
import static com.flink.platform.web.dto.ResultInfo.success;

/** Explorer folders for workflow definitions. */
@RestController
@RequestMapping("/job-folders")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class JobFolderController {

    private final JobFolderService folderService;

    private final JobFolderWriteService folderWriteService;

    @RequirePermission(TASK_EDIT)
    @Auditable(type = FOLDER, operation = OperationType.INSERT)
    @PostMapping
    public ResultInfo<Long> create(@RequestBody JobFolderRequest request) {
        var errorMsg = request.validateOnCreate();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var parentId = request.parentOrRoot();
        if (parentId != ROOT_PARENT_ID && folderService.findFolder(parentId) == null) {
            return failure(ERROR_PARAMETER, "The parent folder doesn't exist");
        }
        if (folderService.findFolder(request.getName(), parentId) != null) {
            return failure(ERROR_PARAMETER, "A folder with the same name already exists");
        }

        var folder = request.getJobFolder();
        folder.setId(null);
        folder.setStatus(ENABLE);
        folder.setParentId(parentId);
        folder.setWorkspaceId(RequestContext.requireWorkspaceId());
        return folderWriteService.create(folder) ? success(folder.getId()) : failure(SERVICE_ERROR);
    }

    @RequirePermission(TASK_EDIT)
    @Auditable(type = FOLDER, operation = OperationType.UPDATE)
    @PutMapping("/{folderId}")
    public ResultInfo<Long> update(@PathVariable Long folderId, @RequestBody JobFolderRequest request) {
        request.setId(folderId);
        var errorMsg = request.validateOnUpdate();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var folder = folderService.findFolder(folderId);
        if (folder == null) {
            return failure(ERROR_PARAMETER, "The folder does not exist");
        }

        if (request.getName() != null) {
            var sibling = folderService.findFolder(request.getName(), folder.getParentId());
            if (sibling != null && !folderId.equals(sibling.getId())) {
                return failure(ERROR_PARAMETER, "A folder with the same name already exists");
            }
        }

        return folderWriteService.update(request.getJobFolder()) ? success(folderId) : failure(SERVICE_ERROR);
    }

    @RequirePermission(TASK_EDIT)
    @Auditable(type = FOLDER, operation = OperationType.UPDATE)
    @PostMapping("/{folderId}/move")
    public ResultInfo<Long> move(@PathVariable Long folderId, @RequestBody JobFolderRequest request) {
        request.setId(folderId);
        var errorMsg = request.validateOnMove();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var parentId = request.parentOrRoot();
        if (parentId != ROOT_PARENT_ID && folderService.findFolder(parentId) == null) {
            return failure(ERROR_PARAMETER, "The parent folder doesn't exist");
        }

        return folderWriteService.move(folderId, parentId) ? success(folderId) : failure(SERVICE_ERROR);
    }

    @RequirePermission(TASK_EDIT)
    @Auditable(type = FOLDER, operation = OperationType.DELETE)
    @DeleteMapping("/{folderId}")
    public ResultInfo<Long> delete(@PathVariable Long folderId) {
        return folderWriteService.delete(folderId) ? success(folderId) : failure(SERVICE_ERROR);
    }

    @RequirePermission(TASK_EDIT)
    @Auditable(type = FOLDER, operation = OperationType.UPDATE)
    @PostMapping("/{folderId}/restore")
    public ResultInfo<Long> restore(@PathVariable Long folderId) {
        return folderWriteService.restore(folderId) ? success(folderId) : failure(SERVICE_ERROR);
    }

    @RequirePermission(TASK_VIEW)
    @GetMapping("/{folderId}")
    public ResultInfo<JobFolder> get(@PathVariable Long folderId) {
        return success(folderService.getById(folderId));
    }

    @RequirePermission(TASK_VIEW)
    @GetMapping
    public ResultInfo<List<JobFolder>> list(@RequestParam(name = "parentId", required = false) Long folderId) {
        var parentId = FolderUtil.folderIdOrRoot(folderId);
        return success(folderService.listChildren(parentId));
    }

    @RequirePermission(TASK_VIEW)
    @GetMapping({"/children", "/{folderId}/children"})
    public ResultInfo<JobFolderChildren> children(@PathVariable(name = "folderId", required = false) Long folderId) {
        var parentId = FolderUtil.folderIdOrRoot(folderId);
        var folders = folderService.listChildren(parentId);
        var flows = folderService.listFlowsInFolder(parentId);
        return success(new JobFolderChildren(folders, flows));
    }

    /** Soft-deleted folders for the trash, newest first. */
    @RequirePermission(TASK_VIEW)
    @GetMapping("/deleted")
    public ResultInfo<List<JobFolder>> deleted() {
        return success(folderService.listByStatus(DELETED));
    }
}
