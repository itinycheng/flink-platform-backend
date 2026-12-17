package com.flink.platform.dao.query;

import com.flink.platform.common.enums.Status;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** Query parameters for paging workspaces. */
@Data
@EqualsAndHashCode(callSuper = true)
public class WorkspacePageQuery extends BasePageQuery {

    private String name;

    private Status status;
}
