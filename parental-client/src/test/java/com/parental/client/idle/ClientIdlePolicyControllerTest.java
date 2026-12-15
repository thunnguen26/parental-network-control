package com.parental.client.idle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.parental.client.power.PowerCommandExecutor;
import com.parental.common.protocol.ActionType;
import com.parental.common.protocol.IdleState;
import com.parental.common.protocol.payload.IdleStatusPayload;

class ClientIdlePolicyControllerTest {

    @Test
    void reportsThresholdsLocksOnceAndResetsAfterInput() {
        AtomicLong idleMillis = new AtomicLong(100);
        List<IdleState> shownStates = new CopyOnWriteArrayList<>();
        List<IdleStatusPayload> sentStatuses = new CopyOnWriteArrayList<>();
        List<ActionType> executedActions = new CopyOnWriteArrayList<>();
        PowerCommandExecutor powerExecutor = action -> {
            executedActions.add(action);
            return PowerCommandExecutor.Result.accepted("locked");
        };
        try (ClientIdlePolicyController controller = new ClientIdlePolicyController(
                idleMillis::get, powerExecutor, shownStates::add, sentStatuses::add)) {
            controller.setEnabled(true);

            idleMillis.set(5_100);
            controller.pollNow();
            assertEquals(IdleState.WARNING_YELLOW, sentStatuses.get(sentStatuses.size() - 1).state());

            idleMillis.set(10_100);
            controller.pollNow();
            assertEquals(IdleState.WARNING_RED, sentStatuses.get(sentStatuses.size() - 1).state());

            idleMillis.set(15_100);
            controller.pollNow();
            assertEquals(IdleState.LOCKED, sentStatuses.get(sentStatuses.size() - 1).state());
            assertEquals(List.of(ActionType.LOCK_SESSION), executedActions);

            idleMillis.set(16_100);
            controller.pollNow();
            assertEquals(IdleState.LOCKED, sentStatuses.get(sentStatuses.size() - 1).state());
            assertEquals(1, executedActions.size());

            idleMillis.set(100);
            controller.pollNow();
            assertEquals(IdleState.ACTIVE, sentStatuses.get(sentStatuses.size() - 1).state());
            assertTrue(shownStates.contains(IdleState.WARNING_YELLOW));
            assertTrue(shownStates.contains(IdleState.WARNING_RED));
        }
    }

    @Test
    void disablingPolicyPreventsLock() {
        AtomicLong idleMillis = new AtomicLong(200);
        List<IdleStatusPayload> sentStatuses = new CopyOnWriteArrayList<>();
        List<ActionType> executedActions = new CopyOnWriteArrayList<>();
        PowerCommandExecutor powerExecutor = action -> {
            executedActions.add(action);
            return PowerCommandExecutor.Result.accepted("locked");
        };
        try (ClientIdlePolicyController controller = new ClientIdlePolicyController(
                idleMillis::get, powerExecutor, state -> { }, sentStatuses::add)) {
            controller.setEnabled(true);
            idleMillis.set(10_200);
            controller.pollNow();
            controller.setEnabled(false);

            idleMillis.set(20_200);
            controller.pollNow();

            assertEquals(IdleState.DISABLED, sentStatuses.get(sentStatuses.size() - 1).state());
            assertTrue(executedActions.isEmpty());
        }
    }
}
