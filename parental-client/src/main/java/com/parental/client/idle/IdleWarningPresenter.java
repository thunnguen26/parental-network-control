package com.parental.client.idle;

import com.parental.common.protocol.IdleState;

/** Presents the current idle-warning state locally on the Client. */
@FunctionalInterface
public interface IdleWarningPresenter {
    void show(IdleState state);
}
