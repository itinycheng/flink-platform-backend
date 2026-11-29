package com.flink.platform.dao.service;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.flink.platform.common.enums.JobFlowStatus;
import com.flink.platform.common.exception.ApiRequestException;
import com.flink.platform.common.model.JobVertex;
import com.flink.platform.common.util.FolderUtil;
import com.flink.platform.common.util.StringUtil;
import com.flink.platform.common.util.UuidGenerator;
import com.flink.platform.dao.entity.JobFlow;
import com.flink.platform.dao.entity.JobFlowDag;
import com.flink.platform.dao.entity.JobFlowDag.EdgeLayout;
import com.flink.platform.dao.entity.JobFlowDag.NodeLayout;
import com.flink.platform.dao.entity.JobFlowRun;
import com.flink.platform.dao.entity.JobInfo;
import com.flink.platform.dao.entity.JobRunInfo;
import com.flink.platform.dao.entity.task.ConditionJob;
import com.flink.platform.dao.mapper.JobFlowMapper;
import com.flink.platform.dao.query.JobFlowPageQuery;
import com.flink.platform.dao.view.JobFlowDetails;
import com.flink.platform.dao.view.JobFlowLatestRun;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.flink.platform.common.enums.JobFlowStatus.OFFLINE;
import static com.flink.platform.common.enums.JobFlowStatus.ONLINE;
import static com.flink.platform.common.enums.JobFlowType.JOB_LIST;
import static com.flink.platform.common.enums.JobType.CONDITION;
import static com.flink.platform.common.enums.ResponseStatus.ERROR_PARAMETER;
import static com.flink.platform.common.util.FolderUtil.ROOT_PARENT_ID;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.stream.Collectors.toList;
import static org.apache.commons.collections4.CollectionUtils.isEmpty;
import static org.apache.commons.collections4.CollectionUtils.isNotEmpty;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

/** job config info. */
@Service
@DS("master_platform")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class JobFlowService extends ServiceImpl<JobFlowMapper, JobFlow> {

    private final JobInfoService jobInfoService;

    private final JobFlowRunService jobFlowRunService;

    private final JobRunInfoService jobRunInfoService;

    private final JobFolderService jobFolderService;

    @Transactional(propagation = Propagation.MANDATORY)
    public JobFlow lockForUpdate(Long flowId) {
        return getOne(new QueryWrapper<JobFlow>()
                .lambda()
                .select(JobFlow::getId)
                .eq(JobFlow::getId, flowId)
                .last("FOR UPDATE"));
    }

    public boolean createInFolder(JobFlow jobFlow) {
        var folderId = FolderUtil.folderIdOrRoot(jobFlow.getFolderId());
        requireFolderUnlessRoot(folderId);
        jobFlow.setFolderId(folderId);
        return save(jobFlow);
    }

    public boolean moveToFolder(Long flowId, Long folderId) {
        requireFolderUnlessRoot(folderId);
        var update = new JobFlow();
        update.setId(flowId);
        update.setFolderId(folderId);
        return updateById(update);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JobFlow cloneJobFlow(long flowId, Long userId) {
        final var jobFlow = getById(flowId);
        jobFlow.setId(null);

        var nameCopied = "%s-copy_%d".formatted(jobFlow.getName(), System.currentTimeMillis());
        jobFlow.setName(StringUtil.truncateByBytes(nameCopied, 64, true));
        jobFlow.setCode(UuidGenerator.generateShortUuid());
        jobFlow.setStatus(OFFLINE);
        jobFlow.setUserId(userId);
        createInFolder(jobFlow);

        var flow = jobFlow.getFlow();
        if (flow == null) {
            flow = new JobFlowDag();
        }

        // clone jobs in workflow.
        var vertices = flow.getVertices();
        var newIdMap = new HashMap<Long, Long>(vertices.size());
        for (var vertex : vertices) {
            var jobInfo = jobInfoService.getById(vertex.getJobId());
            jobInfo.setId(null);
            jobInfo.setFlowId(jobFlow.getId());
            jobInfo.setName("%s-copy".formatted(jobInfo.getName()));
            jobInfo.setUserId(userId);
            jobInfoService.save(jobInfo);
            newIdMap.put(vertex.getJobId(), jobInfo.getId());
        }

        // update vertices.
        for (var vertex : flow.getVertices()) {
            var newJobId = newIdMap.get(vertex.getJobId());
            vertex.setId(newJobId);
            vertex.setJobId(newJobId);
        }

        // update edges.
        for (var edge : flow.getEdges()) {
            edge.setFromVId(newIdMap.get(edge.getFromVId()));
            edge.setToVId(newIdMap.get(edge.getToVId()));
        }

        // update nodeLayouts.
        var nodeLayouts = flow.getNodeLayouts();
        var newNodeLayouts = new HashMap<Long, NodeLayout>(nodeLayouts.size());
        for (var entry : nodeLayouts.entrySet()) {
            var newId = newIdMap.get(entry.getKey());
            newNodeLayouts.put(newId, entry.getValue());
        }
        flow.setNodeLayouts(newNodeLayouts);

        // update edgeLayouts.
        var edgeLayouts = flow.getEdgeLayouts();
        var newEdgeLayouts = new HashMap<Long, EdgeLayout>(edgeLayouts.size());
        for (var entry : edgeLayouts.entrySet()) {
            var newId = newIdMap.get(entry.getKey());
            newEdgeLayouts.put(newId, entry.getValue());
        }
        flow.setEdgeLayouts(newEdgeLayouts);

        // copy jobs not in workflow.
        if (JOB_LIST.equals(jobFlow.getType())) {
            var jobIds = vertices.stream().map(JobVertex::getJobId).toList();
            jobInfoService
                    .list(new QueryWrapper<JobInfo>()
                            .lambda()
                            .eq(JobInfo::getFlowId, flowId)
                            .in(isNotEmpty(jobIds), JobInfo::getId, jobIds))
                    .forEach(jobInfo -> {
                        jobInfo.setId(null);
                        jobInfo.setFlowId(jobFlow.getId());
                        jobInfo.setName("%s-copy".formatted(jobInfo.getName()));
                        jobInfo.setUserId(userId);
                        jobInfoService.save(jobInfo);
                    });
        }

        // update workflow.
        jobFlow.setFlow(flow);
        updateFlowById(jobFlow);
        return jobFlow;
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteAllById(long flowId) {
        var jobInfoList =
                jobInfoService.list(new QueryWrapper<JobInfo>().lambda().eq(JobInfo::getFlowId, flowId));
        if (isNotEmpty(jobInfoList)) {
            var jobIds = jobInfoList.stream().map(JobInfo::getId).collect(toList());
            jobRunInfoService.remove(new QueryWrapper<JobRunInfo>().lambda().in(JobRunInfo::getJobId, jobIds));
            jobInfoService.remove(new QueryWrapper<JobInfo>().lambda().in(JobInfo::getId, jobIds));
        }
        jobFlowRunService.remove(new QueryWrapper<JobFlowRun>().lambda().eq(JobFlowRun::getFlowId, flowId));
        remove(new QueryWrapper<JobFlow>().lambda().eq(JobFlow::getId, flowId));
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateJobAndSyncPrecondition(JobInfo job) {
        jobInfoService.updateById(job);
        if (!CONDITION.equals(job.getType())) {
            return;
        }
        if (job.getFlowId() == null || job.getConfig() == null) {
            return;
        }

        var config = job.getConfig().unwrap(ConditionJob.class);
        if (config == null || config.getCondition() == null) {
            return;
        }

        var jobFlow = getById(job.getFlowId());
        if (jobFlow == null) {
            return;
        }

        var flow = jobFlow.getFlow();
        if (flow == null) {
            return;
        }

        flow.getVertices().stream()
                .filter(v -> job.getId().equals(v.getJobId()))
                .filter(v -> config.getCondition() != v.getPrecondition())
                .forEach(v -> {
                    v.setPrecondition(config.getCondition());
                    var newJobFlow = new JobFlow();
                    newJobFlow.setId(jobFlow.getId());
                    newJobFlow.setFlow(flow);
                    updateById(newJobFlow);
                });
    }

    public void updateFlowById(JobFlow origin) {
        if (origin.getId() == null) {
            return;
        }

        var newJobFlow = new JobFlow();
        newJobFlow.setId(origin.getId());
        if (origin.getFlow() != null) {
            newJobFlow.setFlow(origin.getFlow());
        } else {
            newJobFlow.setFlow(new JobFlowDag());
        }
        updateById(newJobFlow);
    }

    public JobFlowRun copyToJobFlowRun(JobFlow jobFlow) {
        var jobFlowRun = new JobFlowRun();
        jobFlowRun.setName(jobFlow.getName());
        jobFlowRun.setFlowId(jobFlow.getId());
        jobFlowRun.setUserId(jobFlow.getUserId());
        jobFlowRun.setWorkspaceId(jobFlow.getWorkspaceId());
        jobFlowRun.setFolderId(jobFlow.getFolderId());
        jobFlowRun.setFlow(jobFlow.getFlow());
        jobFlowRun.setPriority(jobFlow.getPriority());
        jobFlowRun.setTags(jobFlow.getTags());
        jobFlowRun.setAlerts(jobFlow.getAlerts());
        return jobFlowRun;
    }

    public List<JobFlow> getUnscheduledJobFlows() {
        return list(new QueryWrapper<JobFlow>()
                .lambda()
                .eq(JobFlow::getStatus, ONLINE)
                .isNotNull(JobFlow::getCronExpr)
                .ne(JobFlow::getCronExpr, ""));
    }

    public IPage<JobFlowDetails> pageDetails(JobFlowPageQuery query) {
        var wrapper = new LambdaQueryWrapper<JobFlow>()
                .eq(nonNull(query.getId()), JobFlow::getId, query.getId())
                .eq(nonNull(query.getFolderId()), JobFlow::getFolderId, query.getFolderId())
                .eq(nonNull(query.getType()), JobFlow::getType, query.getType())
                .like(isNotBlank(query.getName()), JobFlow::getName, query.getName())
                .like(isNotBlank(query.getTag()), JobFlow::getTags, query.getTag())
                .eq(nonNull(query.getStatus()), JobFlow::getStatus, query.getStatus())
                .ne(isNull(query.getStatus()), JobFlow::getStatus, JobFlowStatus.DELETE)
                .orderByDesc(query.isSortByIdDesc(), JobFlow::getId);
        return baseMapper.selectPageDetails(new Page<>(query.getPage(), query.getSize()), wrapper);
    }

    public Set<Long> listExistingFlowIds(Set<Long> flowIds) {
        if (isEmpty(flowIds)) {
            return Set.of();
        }

        return baseMapper.selectExistingFlowIds(flowIds);
    }

    public Map<Long, JobFlowLatestRun> mapLatestRunByFlowId(List<Long> flowIds) {
        if (isEmpty(flowIds)) {
            return Map.of();
        }

        var latestRuns = new HashMap<Long, JobFlowLatestRun>();
        baseMapper.selectLatestRunPerFlow(flowIds).forEach(flow -> latestRuns.put(flow.getFlowId(), flow));
        return latestRuns;
    }

    private void requireFolderUnlessRoot(long folderId) {
        if (folderId == ROOT_PARENT_ID) {
            return;
        }

        if (jobFolderService.findFolder(folderId) == null) {
            throw new ApiRequestException(ERROR_PARAMETER, "The folder does not exist");
        }
    }
}
