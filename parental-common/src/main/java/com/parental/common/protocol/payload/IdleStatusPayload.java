package com.parental.common.protocol.payload;

import com.parental.common.protocol.IdleState;

/** Client → Server: chỉ báo trạng thái idle, không chứa dữ liệu input. */
public record IdleStatusPayload(IdleState state) {
    public IdleStatusPayload {
        if (state == null) {
            state = IdleState.UNSUPPORTED;
        }
    }
}
