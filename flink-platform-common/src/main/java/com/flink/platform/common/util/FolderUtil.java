package com.flink.platform.common.util;

/**
 * folder util.
 */
public class FolderUtil {

    public static final long ROOT_PARENT_ID = 0L;

    public static Long folderIdOrRoot(Long folderId) {
        return folderId == null ? ROOT_PARENT_ID : folderId;
    }
}
