package com.flink.platform.web.dto.response;

import com.flink.platform.dao.entity.JobFlow;
import com.flink.platform.dao.entity.JobFolder;

import java.util.List;

/** Direct child folders and workflows in one Explorer directory. */
public record JobFolderChildren(List<JobFolder> folders, List<JobFlow> flows) {}
