package dev.kerbline.simulator;

import java.util.List;

/**
 * How a day went.
 *
 * @param inTime orders that came before the end of the promise
 * @param late orders that came after it
 * @param never orders that nobody has brought when the day was over
 * @param lateMinutes how much too late the late ones were, all together
 * @param meters what the couriers rode
 * @param waitedMinutes how long they stood in front of doors for nothing
 * @param moved orders that went to somebody else because their courier had fallen behind
 * @param planningMillis how long each round took that had something to plan
 */
record Result(
        int inTime,
        int late,
        int never,
        double lateMinutes,
        double meters,
        double waitedMinutes,
        int moved,
        List<Double> planningMillis) {

    Result {
        planningMillis = List.copyOf(planningMillis);
    }

    int orders() {
        return inTime + late + never;
    }

    /** The same without the times of the machine. */
    Result withoutTimes() {
        return new Result(inTime, late, never, lateMinutes, meters, waitedMinutes, moved, List.of());
    }
}
