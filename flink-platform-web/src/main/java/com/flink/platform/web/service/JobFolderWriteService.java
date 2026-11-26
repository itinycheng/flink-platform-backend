package com.flink.platform.web.service;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.flink.platform.common.exception.DefinitionException;
import com.flink.platform.dao.entity.JobFolder;
import com.flink.platform.dao.service.JobFolderService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static com.flink.platform.common.enums.ResponseStatus.ERROR_PARAMETER;
import static com.flink.platform.common.enums.Status.DELETED;
import static com.flink.platform.common.enums.Status.ENABLE;
import static com.flink.platform.common.util.FolderUtil.ROOT_PARENT_ID;

/** Validates and writes changes to the folder hierarchy. */
@Service
@DS("master_platform")
@RequiredArgsConstructor
public class JobFolderWriteService {

    private final JobFolderService folderService;

    public boolean create(JobFolder folder) {
        return folderService.save(folder);
    }

    public boolean update(JobFolder update) {
        return folderService.updateById(update);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean move(long folderId, long parentId) {
        var folder = lockForUpdateOrThrow(folderId);
        if (folder.getParentId() == parentId) {
            return true;
        }

        if (folderService.wouldCreateCycle(folderId, parentId)) {
            throw new DefinitionException(ERROR_PARAMETER, "The destination must be outside the folder subtree");
        }

        var existing = folderService.findFolder(folder.getName(), parentId);
        if (existing != null && !existing.getId().equals(folderId)) {
            throw new DefinitionException(ERROR_PARAMETER, "A folder with the same name already exists");
        }

        var update = new JobFolder();
        update.setId(folderId);
        update.setParentId(parentId);
        return folderService.updateById(update);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean delete(long folderId) {
        var folder = lockForUpdateOrThrow(folderId);
        if (folder.getStatus() == DELETED) {
            return true;
        }

        if (folderService.hasChildren(folderId)) {
            throw new DefinitionException(ERROR_PARAMETER, "The folder has children");
        }

        var update = new JobFolder();
        update.setId(folderId);
        update.setStatus(DELETED);
        return folderService.updateById(update);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean restore(long folderId) {
        var folder = lockForUpdateOrThrow(folderId);
        if (folder.getStatus() == ENABLE) {
            return true;
        }

        var parentId = folder.getParentId();
        if (parentId != ROOT_PARENT_ID && folderService.findFolder(parentId) == null) {
            throw new DefinitionException(ERROR_PARAMETER, "The parent folder does not exist");
        }

        var update = new JobFolder();
        update.setId(folderId);
        update.setStatus(ENABLE);
        return folderService.updateById(update);
    }

    private JobFolder lockForUpdateOrThrow(Long folderId) {
        var folder = folderService.lockForUpdate(folderId);
        if (folder == null) {
            throw new DefinitionException(ERROR_PARAMETER, "The folder doesn't exist, id" + folderId);
        }
        return folder;
    }
}
