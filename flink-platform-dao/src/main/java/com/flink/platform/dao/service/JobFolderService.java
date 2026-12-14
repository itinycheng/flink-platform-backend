package com.flink.platform.dao.service;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.flink.platform.common.enums.Status;
import com.flink.platform.dao.entity.JobFlow;
import com.flink.platform.dao.entity.JobFolder;
import com.flink.platform.dao.mapper.JobFlowMapper;
import com.flink.platform.dao.mapper.JobFolderMapper;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;

import static com.flink.platform.common.enums.JobFlowStatus.DELETE;
import static com.flink.platform.common.enums.Status.ENABLE;
import static com.flink.platform.common.util.FolderUtil.ROOT_PARENT_ID;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

/** Manages the workspace-scoped workflow folder hierarchy and flow placement. */
@NullMarked
@Service
@DS("master_platform")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class JobFolderService extends ServiceImpl<JobFolderMapper, JobFolder> {

    private final JobFlowMapper jobFlowMapper;

    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable JobFolder lockForUpdate(long folderId) {
        return getOne(new QueryWrapper<JobFolder>()
                .lambda()
                .eq(JobFolder::getId, folderId)
                .last("FOR UPDATE"));
    }

    public @Nullable JobFolder findFolder(Long folderId) {
        return getOptById(folderId).orElse(null);
    }

    public @Nullable JobFolder findFolder(String name, Long parentId) {
        return getOne(new QueryWrapper<JobFolder>()
                .lambda()
                .eq(isNotBlank(name), JobFolder::getName, name)
                .eq(JobFolder::getParentId, parentId));
    }

    public List<JobFolder> listChildren(long parentId) {
        return list(new QueryWrapper<JobFolder>()
                .lambda()
                .eq(JobFolder::getParentId, parentId)
                .eq(JobFolder::getStatus, ENABLE)
                .orderByAsc(JobFolder::getId));
    }

    /** Folders in the given status, newest first; used by the trash listing. */
    public List<JobFolder> listByStatus(Status status) {
        return list(new QueryWrapper<JobFolder>()
                .lambda()
                .eq(JobFolder::getStatus, status)
                .orderByDesc(JobFolder::getId));
    }

    public List<JobFlow> listFlowsInFolder(long folderId) {
        return jobFlowMapper.selectList(new QueryWrapper<JobFlow>()
                .lambda()
                .select(JobFlow::getId, JobFlow::getName, JobFlow::getType, JobFlow::getStatus)
                .eq(JobFlow::getFolderId, folderId)
                .ne(JobFlow::getStatus, DELETE)
                .orderByAsc(JobFlow::getId));
    }

    public boolean hasChildren(long folderId) {
        if (count(new QueryWrapper<JobFolder>()
                        .lambda()
                        .eq(JobFolder::getParentId, folderId)
                        .eq(JobFolder::getStatus, ENABLE))
                > 0) {
            return true;
        }

        return jobFlowMapper.selectCount(new QueryWrapper<JobFlow>().lambda().eq(JobFlow::getFolderId, folderId)) > 0;
    }

    public boolean wouldCreateCycle(long folderId, long currentId) {
        var visited = new HashSet<Long>();
        while (currentId != ROOT_PARENT_ID) {
            if (currentId == folderId || !visited.add(currentId)) {
                return true;
            }
            var current = findFolder(currentId);
            if (current == null) {
                return false;
            }
            currentId = current.getParentId();
        }
        return false;
    }
}
