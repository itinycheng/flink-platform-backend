package com.flink.platform.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.flink.platform.common.annotation.TenantId;
import com.flink.platform.common.enums.Status;
import lombok.AccessLevel;
import lombok.Data;
import lombok.Setter;

import java.time.LocalDateTime;

/** Workspace-scoped folder for workflow definitions. */
@Data
@TableName("t_job_folder")
public class JobFolder implements Identifiable {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TenantId
    private Long workspaceId;

    /** Zero denotes the virtual workspace root. */
    private Long parentId;

    private String name;

    private String description;

    /** ENABLE or DELETED; DISABLE is not used for folders. */
    private Status status;

    @Setter(AccessLevel.NONE)
    private LocalDateTime createTime;

    @Setter(AccessLevel.NONE)
    @TableField(update = "now()", updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime updateTime;
}
