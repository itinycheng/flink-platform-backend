package com.flink.platform.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.Jackson3TypeHandler;
import com.flink.platform.common.annotation.TenantId;
import com.flink.platform.common.enums.JobFlowStatus;
import com.flink.platform.common.enums.JobFlowType;
import com.flink.platform.dao.entity.alert.AlertConfigList;
import lombok.AccessLevel;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.Map;

/** job flow. */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = false)
@TableName(value = "t_job_flow", autoResultMap = true)
public class JobFlow implements Identifiable {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** unique code. */
    private String code;

    /** flow name. */
    private String name;

    /** user id. */
    private Long userId;

    /** workspace id. */
    @TenantId
    private Long workspaceId;

    /** current explorer folder. */
    private Long folderId;

    /** job flow description. */
    private String description;

    private JobFlowType type;

    /** crontab. */
    private String cronExpr;

    /** job flow JSON. */
    @TableField(typeHandler = Jackson3TypeHandler.class)
    private JobFlowDag flow;

    /** the flows this flow depends on; it only starts once all are satisfied. */
    @TableField(typeHandler = Jackson3TypeHandler.class)
    private DependencyConfig dependsOn;

    private Integer priority;

    @TableField(typeHandler = Jackson3TypeHandler.class)
    private ExecutionConfig config;

    @TableField(typeHandler = Jackson3TypeHandler.class)
    private StringArrayList tags;

    /** alert strategy. */
    @TableField(typeHandler = Jackson3TypeHandler.class)
    private AlertConfigList alerts;

    @TableField(typeHandler = Jackson3TypeHandler.class)
    private Timeout timeout;

    @TableField(typeHandler = Jackson3TypeHandler.class)
    private Map<String, Object> params;

    /** status. */
    private JobFlowStatus status;

    /** create time. */
    @Setter(AccessLevel.NONE)
    private LocalDateTime createTime;

    /** update time. */
    @TableField(update = "now()", updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime updateTime;
}
