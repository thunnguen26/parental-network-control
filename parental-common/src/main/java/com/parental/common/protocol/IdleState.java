package com.parental.common.protocol;

/** Trạng thái idle được Client gửi sau khi đổi mức hoạt động. */
public enum IdleState {
    DISABLED,
    ACTIVE,
    WARNING_YELLOW,
    WARNING_RED,
    LOCKED,
    LOCK_FAILED,
    UNSUPPORTED
}
