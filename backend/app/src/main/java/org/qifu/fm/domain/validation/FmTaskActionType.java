package org.qifu.fm.domain.validation;

/** Persisted audit codes. API-specific permissions and allowed operations remain separate. */
public enum FmTaskActionType {
    SUBMIT, APPROVE, REJECT, RETURN, RESUBMIT, WITHDRAW, CANCEL, TRANSFER,
    DELEGATE, RESOLVE, ADD_SIGN, ADD_SIGN_COMPLETE,
    PARALLEL_ADD_SIGN_START, PARALLEL_ADD_SIGN_AGREE, PARALLEL_ADD_SIGN_DISAGREE,
    PARALLEL_ADD_SIGN_COMPLETE, PARALLEL_ADD_SIGN_CANCEL, PARALLEL_ADD_SIGN_REASSIGN,
    COMMENT, ADMIN_REASSIGN, TERMINATE;

    public static FmTaskActionType require(String code) {
        if (code != null) {
            for (FmTaskActionType type : values()) {
                if (type.name().equals(code)) {
                    return type;
                }
            }
        }
        throw new IllegalArgumentException("不支援的簽核動作");
    }
}
