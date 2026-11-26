package com.flink.platform.web.dto.request;

import com.flink.platform.common.util.FolderUtil;
import com.flink.platform.dao.entity.JobFolder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Delegate;
import org.apache.commons.lang3.StringUtils;

/** Folder create, update, and move payload; the folder is addressed by the request path. */
@Getter
@NoArgsConstructor
public class JobFolderRequest {

    @Delegate
    private final JobFolder jobFolder = new JobFolder();

    public String validateOnCreate() {
        return nameNotBlank();
    }

    public String validateOnUpdate() {
        var errorMsg = idNotNull();
        if (errorMsg != null) {
            return errorMsg;
        }

        return nameNotBlankIfNotNull();
    }

    public String validateOnMove() {
        return idNotNull();
    }

    public String idNotNull() {
        return getId() == null ? "The folder id cannot be null" : null;
    }

    public String nameNotBlankIfNotNull() {
        return getName() != null ? nameNotBlank() : null;
    }

    public String nameNotBlank() {
        return StringUtils.isBlank(getName()) ? "The folder name cannot be blank" : null;
    }

    public long parentOrRoot() {
        return FolderUtil.folderIdOrRoot(getParentId());
    }
}
