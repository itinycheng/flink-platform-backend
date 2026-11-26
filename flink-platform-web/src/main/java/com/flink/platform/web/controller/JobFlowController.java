package com.flink.platform.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.flink.platform.common.annotation.Auditable;
import com.flink.platform.common.constants.Constant;
import com.flink.platform.common.enums.JobFlowStatus;
import com.flink.platform.common.enums.JobFlowType;
import com.flink.platform.common.enums.OperationType;
import com.flink.platform.common.util.DateUtil;
import com.flink.platform.common.util.FolderUtil;
import com.flink.platform.common.util.JsonUtil;
import com.flink.platform.common.util.UuidGenerator;
import com.flink.platform.dao.entity.ExecutionConfig;
import com.flink.platform.dao.entity.JobFlow;
import com.flink.platform.dao.entity.JobFlowDag;
import com.flink.platform.dao.entity.User;
import com.flink.platform.dao.query.JobFlowPageQuery;
import com.flink.platform.dao.service.JobFlowService;
import com.flink.platform.dao.service.JobInfoService;
import com.flink.platform.dao.service.JobRunInfoService;
import com.flink.platform.dao.view.JobFlowDetails;
import com.flink.platform.web.annotation.RequirePermission;
import com.flink.platform.web.common.RequestContext;
import com.flink.platform.web.config.WorkerConfig;
import com.flink.platform.web.dto.ResultInfo;
import com.flink.platform.web.dto.request.JobFlowExecRequest;
import com.flink.platform.web.dto.request.JobFlowRequest;
import com.flink.platform.web.flowrun.FlowRunBizService;
import com.flink.platform.web.quartz.QuartzService;
import com.flink.platform.web.service.FlowScheduleService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.flink.platform.common.constants.JobConstant.CONFIG;
import static com.flink.platform.common.constants.JobConstant.SCHEDULE_TIME;
import static com.flink.platform.common.constants.JobConstant.USER_ID;
import static com.flink.platform.common.enums.EntityType.FLOW;
import static com.flink.platform.common.enums.JobFlowStatus.DELETE;
import static com.flink.platform.common.enums.JobFlowStatus.OFFLINE;
import static com.flink.platform.common.enums.JobFlowStatus.ONLINE;
import static com.flink.platform.common.enums.JobFlowStatus.SCHEDULING;
import static com.flink.platform.common.enums.JobFlowType.JOB_FLOW;
import static com.flink.platform.common.enums.JobFlowType.JOB_LIST;
import static com.flink.platform.common.enums.Permission.TASK_EDIT;
import static com.flink.platform.common.enums.Permission.TASK_EXEC;
import static com.flink.platform.common.enums.Permission.TASK_PURGE;
import static com.flink.platform.common.enums.Permission.TASK_VIEW;
import static com.flink.platform.common.enums.ResponseStatus.ERROR_PARAMETER;
import static com.flink.platform.common.enums.ResponseStatus.EXIST_UNFINISHED_PROCESS;
import static com.flink.platform.common.enums.ResponseStatus.FLOW_ALREADY_IN_USE;
import static com.flink.platform.common.enums.ResponseStatus.FLOW_ALREADY_SCHEDULED;
import static com.flink.platform.common.enums.ResponseStatus.FLOW_NOT_IN_DELETED_STATUS;
import static com.flink.platform.common.enums.ResponseStatus.INVALID_STATUS;
import static com.flink.platform.common.enums.ResponseStatus.INVALID_WORKFLOW_TYPE;
import static com.flink.platform.common.enums.ResponseStatus.NOT_RUNNABLE_STATUS;
import static com.flink.platform.common.enums.ResponseStatus.NOT_SUPPORT_SCHEDULING;
import static com.flink.platform.common.enums.ResponseStatus.NO_CRONTAB_SET;
import static com.flink.platform.common.enums.ResponseStatus.SERVICE_ERROR;
import static com.flink.platform.common.enums.ResponseStatus.UNABLE_SCHEDULING_JOB_FLOW;
import static com.flink.platform.common.enums.ResponseStatus.USER_HAVE_NO_PERMISSION;
import static com.flink.platform.web.dto.ResultInfo.failure;
import static com.flink.platform.web.dto.ResultInfo.success;
import static java.util.stream.Collectors.toList;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

/** crud job flow. */
@RestController
@RequestMapping("/jobFlow")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class JobFlowController {

    private final JobFlowService jobFlowService;

    private final FlowRunBizService flowRunBizService;

    private final FlowScheduleService flowScheduleService;

    private final QuartzService quartzService;

    private final JobInfoService jobInfoService;

    private final JobRunInfoService jobRunService;

    private final WorkerConfig workerConfig;

    @RequirePermission(TASK_EDIT)
    @Auditable(type = FLOW, operation = OperationType.INSERT)
    @PostMapping(value = "/create")
    public ResultInfo<Long> create(
            @RequestAttribute(value = Constant.SESSION_USER) User loginUser,
            @RequestBody JobFlowRequest jobFlowRequest) {
        setDefaultConfig(jobFlowRequest);
        var errorMsg = jobFlowRequest.validateOnCreate();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var jobFlow = jobFlowRequest.getJobFlow();
        jobFlow.setId(null);
        jobFlow.setCode(UuidGenerator.generateShortUuid());
        jobFlow.setUserId(loginUser.getId());
        jobFlow.setWorkspaceId(RequestContext.requireWorkspaceId());
        jobFlow.setStatus(OFFLINE);
        if (JOB_LIST.equals(jobFlow.getType())) {
            jobFlow.setStatus(ONLINE);
            jobFlow.setFlow(new JobFlowDag());
        }
        return jobFlowService.createInFolder(jobFlow) ? success(jobFlow.getId()) : failure(SERVICE_ERROR);
    }

    @RequirePermission(TASK_EDIT)
    @Auditable(type = FLOW, operation = OperationType.UPDATE)
    @PostMapping(value = "/update")
    public ResultInfo<Long> update(@RequestBody JobFlowRequest jobFlowRequest) {
        if (jobFlowRequest.getConfig() != null) {
            setDefaultConfig(jobFlowRequest);
        }

        var errorMsg = jobFlowRequest.validateOnUpdate();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        jobFlowRequest.setCode(null);
        jobFlowRequest.setUserId(null);
        jobFlowRequest.setWorkspaceId(null);
        jobFlowRequest.setFolderId(null);

        if (!OFFLINE.equals(jobFlowRequest.getStatus())) {
            jobFlowService.updateById(jobFlowRequest.getJobFlow());
            return success(jobFlowRequest.getId());
        }

        var job = jobInfoService.findRunnableJobUsingJobFlow(jobFlowRequest.getId());
        if (job != null) {
            return failure(
                    FLOW_ALREADY_IN_USE, "Workflow is already used in workflow : %s".formatted(job.getJobFlowId()));
        }

        jobFlowService.updateById(jobFlowRequest.getJobFlow());
        return success(jobFlowRequest.getId());
    }

    @RequirePermission(TASK_EDIT)
    @Auditable(type = FLOW, operation = OperationType.UPDATE)
    @PostMapping(value = "/updateFlow")
    public ResultInfo<Long> updateFlow(@RequestBody JobFlowRequest jobFlowRequest) {
        var errorMsg = jobFlowRequest.validateOnUpdate();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var jobFlow = jobFlowRequest.getJobFlow();
        jobFlowService.updateFlowById(jobFlow);
        return success(jobFlow.getId());
    }

    @RequirePermission(TASK_VIEW)
    @GetMapping(value = "/get/{flowId}")
    public ResultInfo<JobFlow> get(@PathVariable long flowId) {
        var jobFlow = jobFlowService.getById(flowId);
        return success(jobFlow);
    }

    @RequirePermission(TASK_EDIT)
    @GetMapping(value = "/copy/{flowId}")
    public ResultInfo<Long> copy(
            @PathVariable Long flowId, @RequestAttribute(value = Constant.SESSION_USER) User loginUser) {
        var jobFlow = jobFlowService.cloneJobFlow(flowId, loginUser.getId());
        return success(jobFlow.getId());
    }

    @RequirePermission(TASK_PURGE)
    @Auditable(type = FLOW, operation = OperationType.DELETE)
    @GetMapping(value = "/purge/{flowId}")
    public ResultInfo<Long> purge(@PathVariable long flowId) {
        var jobFlow = jobFlowService.getById(flowId);
        if (jobFlow == null) {
            return failure(ERROR_PARAMETER);
        }

        if (!RequestContext.requireWorkspaceId().equals(jobFlow.getWorkspaceId())) {
            return failure(USER_HAVE_NO_PERMISSION);
        }

        if (!DELETE.equals(jobFlow.getStatus())) {
            return failure(FLOW_NOT_IN_DELETED_STATUS);
        }

        jobFlowService.deleteAllById(flowId);
        return success(flowId);
    }

    @RequirePermission(TASK_VIEW)
    @GetMapping(value = "/page")
    public ResultInfo<IPage<JobFlowDetails>> page(JobFlowPageQuery query) {
        return success(jobFlowService.pageDetails(query));
    }

    @RequirePermission(TASK_EDIT)
    @Auditable(type = FLOW, operation = OperationType.UPDATE)
    @PostMapping(value = "/move/{flowId}")
    public ResultInfo<Long> move(@PathVariable Long flowId, @RequestBody JobFlowRequest request) {
        request.setId(flowId);
        var errorMsg = request.validateOnMove();
        if (errorMsg != null) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var jobFlow = jobFlowService.getById(flowId);
        if (jobFlow == null) {
            return failure(ERROR_PARAMETER, "The workflow does not exist");
        }

        var folderId = FolderUtil.folderIdOrRoot(request.getFolderId());
        if (folderId.equals(jobFlow.getFolderId())) {
            return success(flowId);
        }

        boolean bool = jobFlowService.moveToFolder(flowId, folderId);
        return bool ? success(flowId) : failure(INVALID_STATUS);
    }

    @RequirePermission(TASK_VIEW)
    @GetMapping(value = "/idNameMapList")
    public ResultInfo<List<Map<String, Object>>> idNameMapList(
            @RequestParam(name = "name", required = false) String name,
            @RequestParam(name = "status", required = false) List<JobFlowStatus> status,
            @RequestParam(name = "type", required = false) List<JobFlowType> type) {
        var listMap = jobFlowService
                .list(new QueryWrapper<JobFlow>()
                        .lambda()
                        .select(JobFlow::getId, JobFlow::getName)
                        .like(isNotBlank(name), JobFlow::getName, name)
                        .in(CollectionUtils.isNotEmpty(type), JobFlow::getType, type)
                        .in(CollectionUtils.isNotEmpty(status), JobFlow::getStatus, status))
                .stream()
                .map(jobFlow -> {
                    Map<String, Object> map = new HashMap<>(2);
                    map.put("id", jobFlow.getId());
                    map.put("name", jobFlow.getName());
                    return map;
                })
                .collect(toList());
        return success(listMap);
    }

    @RequirePermission(TASK_EXEC)
    @Auditable(type = FLOW, operation = OperationType.SCHEDULE)
    @GetMapping(value = "/schedule/start/{flowId}")
    public ResultInfo<Long> start(@PathVariable Long flowId) {
        var jobFlowRequest = new JobFlowRequest();
        jobFlowRequest.setId(flowId);
        var errorMsg = jobFlowRequest.idNotNull();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var jobFlow = jobFlowService.getById(flowId);
        var status = jobFlow.getStatus();
        if (status == null || !status.isRunnable()) {
            return failure(NOT_RUNNABLE_STATUS);
        }

        if (SCHEDULING.equals(status)) {
            return failure(FLOW_ALREADY_SCHEDULED);
        }

        if (JOB_FLOW.equals(jobFlow.getType())) {
            if (StringUtils.isEmpty(jobFlow.getCronExpr())) {
                return failure(NO_CRONTAB_SET);
            }

            JobFlowDag flow = jobFlow.getFlow();
            if (flow == null || CollectionUtils.isEmpty(flow.getVertices())) {
                return failure(UNABLE_SCHEDULING_JOB_FLOW);
            }
        }

        switch (jobFlow.getType()) {
            case JOB_LIST:
                var newJobFlow = new JobFlow();
                newJobFlow.setId(jobFlow.getId());
                newJobFlow.setStatus(SCHEDULING);
                jobFlowService.updateById(newJobFlow);
                break;
            case JOB_FLOW:
                flowScheduleService.scheduleJob(jobFlow);
                break;
            default:
                return failure(INVALID_WORKFLOW_TYPE);
        }
        return success(flowId);
    }

    @RequirePermission(TASK_EXEC)
    @Auditable(type = FLOW, operation = OperationType.UNSCHEDULE)
    @GetMapping(value = "/schedule/stop/{flowId}")
    public ResultInfo<Long> stop(@PathVariable Long flowId) {
        var jobFlowRequest = new JobFlowRequest();
        jobFlowRequest.setId(flowId);
        var errorMsg = jobFlowRequest.idNotNull();
        if (StringUtils.isNotBlank(errorMsg)) {
            return failure(ERROR_PARAMETER, errorMsg);
        }

        var jobFlow = jobFlowService.getById(jobFlowRequest.getId());
        if (jobFlow == null) {
            return failure(SERVICE_ERROR, "Job flow not found");
        }

        flowScheduleService.unscheduleJob(jobFlow);
        return success(flowId);
    }

    @RequirePermission(TASK_EXEC)
    @Auditable(type = FLOW, operation = OperationType.RUN)
    @PostMapping(value = "/schedule/runOnce/{flowId}")
    public ResultInfo<Long> runOnce(
            @PathVariable Long flowId,
            @RequestAttribute(value = Constant.SESSION_USER) User loginUser,
            @RequestBody(required = false) JobFlowExecRequest request) {
        var jobFlow = jobFlowService.getById(flowId);
        var status = jobFlow.getStatus();
        if (status == null || !status.isRunnable()) {
            return failure(NOT_RUNNABLE_STATUS);
        }

        ExecutionConfig config = null;
        LocalDateTime scheduleTime = null;
        if (request != null) {
            config = request.getConfig();
            scheduleTime = request.getScheduleTime();
        }

        // TODO: better in sync lock.
        if (JOB_LIST.equals(jobFlow.getType())) {
            // scheduling of job list is unsupported.
            if (config == null || config.getStartJobId() == null) {
                return failure(NOT_SUPPORT_SCHEDULING);
            }

            // check if the start job is finished.
            if (jobRunService.findUnfinishedByJobId(config.getStartJobId()) != null) {
                return failure(EXIST_UNFINISHED_PROCESS);
            }
        } else {
            var executionConfig = new ExecutionConfig();
            executionConfig.mergeFrom(jobFlow.getConfig());
            executionConfig.mergeFrom(config);
            if (flowRunBizService.findRunConflict(flowId, executionConfig, scheduleTime) != null) {
                return failure(EXIST_UNFINISHED_PROCESS);
            }
        }

        // run once.
        var data = new HashMap<String, Object>();
        data.put(CONFIG, JsonUtil.toJsonString(config));
        data.put(SCHEDULE_TIME, DateUtil.formatNullable(scheduleTime));
        data.put(USER_ID, loginUser.getId());
        if (quartzService.runFlowOnce(jobFlow, data)) {
            return success(flowId);
        } else {
            return failure(SERVICE_ERROR);
        }
    }

    // ====================================================
    // ====================== private =====================
    // ====================================================

    private void setDefaultConfig(JobFlowRequest request) {
        var config = new ExecutionConfig();
        config.setMaxJobsPerRun(workerConfig.getPerFlowExecThreads());
        config.setMaxActiveRuns(1);
        config.mergeFrom(request.getConfig());
        request.setConfig(config);
    }
}
