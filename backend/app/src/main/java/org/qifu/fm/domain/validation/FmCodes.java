package org.qifu.fm.domain.validation;

import java.util.Set;

public final class FmCodes {
    private FmCodes() {}

    public static final Set<String> AUTHORITY_TARGETS = Set.of("APPROVAL_LEVEL", "ORG_TITLE", "ORG_DUTY",
            "APPROVAL_GROUP", "FIXED_ACCOUNT");
    public static final Set<String> GROUP_MODES = Set.of("CANDIDATE", "ALL", "SEQUENTIAL");
    public static final Set<String> MANAGER_SOURCES = Set.of("ORG_HEAD", "PARENT_HEAD", "EXPLICIT", "NONE");
    public static final Set<String> DUTY_TYPES = Set.of("APPROVAL", "REVIEW", "NOTIFY");
    public static final Set<String> HEAD_TYPES = Set.of("HEAD", "DEPUTY_HEAD", "ACTING_HEAD");
    public static final Set<String> DELEGATION_SCOPES = Set.of("ALL", "PROCESS", "APPROVAL_GROUP",
            "LEAVE_ALL", "LEAVE_PROCESS", "LEAVE_APPROVAL_GROUP");
    public static final Set<String> TASK_MODES = Set.of("ASSIGNEE", "CANDIDATE", "ALL", "SEQUENTIAL",
            "APPLICANT_CORRECTION");
    public static final Set<String> SELF_APPROVAL = Set.of("ALLOW", "SKIP_TO_NEXT", "REQUIRE_ALTERNATE",
            "INCIDENT");
    public static final Set<String> DUPLICATES = Set.of("KEEP_EACH_LEVEL", "MERGE_CONSECUTIVE",
            "SKIP_ALREADY_APPROVED");
    public static final Set<String> COMMENTS = Set.of("NEVER", "ALWAYS", "ON_REJECT_RETURN");
    public static final Set<String> START_SUBJECTS = Set.of("ALL", "ACCOUNT", "ORG_UNIT", "APPROVAL_GROUP");
}
